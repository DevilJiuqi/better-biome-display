package com.example.darksoulsstylepatch.domain.network;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.server.DomainManifestTable;
import com.example.darksoulsstylepatch.domain.server.DomainService;
import com.example.darksoulsstylepatch.domain.server.DomainStorage;
import com.example.darksoulsstylepatch.util.BbdLog;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;

import com.mojang.authlib.GameProfile;
import java.util.Optional;
import java.util.UUID;

import java.io.File;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * 领域系统网络注册与处理。
 */
public final class DomainNetwork {

    public static final Identifier CHANNEL = Identifier.of("better-biome-display-domain", "channel");

    /** 资源分块大小：64KB（低于 MC 网络帧限制）。 */
    public static final int CHUNK_SIZE = 64 * 1024;

    /** 网络传输用的 GSON（用 Domain 自带的 GSON 实例保证字段一致）。 */
    // 以下 4 个工具成员被 DomainClientNetwork 复用（客户端 → 服务端方向允许），故为 public
    public static final Gson GSON = new Gson();
    public static final Type DOMAIN_LIST_TYPE = new TypeToken<ArrayList<Domain>>() {}.getType();

    // 注：编辑锁申请的"待回调"状态（pendingEditLockSuccess / Denied）已随客户端逻辑
    //     搬到 DomainClientNetwork，main 侧不再需要。

    private DomainNetwork() {}

    /** 注册 payload 类型（服务端 + 客户端通用，在共同入口调用）。 */
    public static void registerPayloadTypes() {
        PayloadTypeRegistry.playC2S().register(DomainPayloads.CreateUpdatePayload.ID, DomainPayloads.CreateUpdatePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.DeletePayload.ID, DomainPayloads.DeletePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.RequestSyncPayload.ID, DomainPayloads.RequestSyncPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.ResourceUploadPayload.ID, DomainPayloads.ResourceUploadPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.ResourceRequestPayload.ID, DomainPayloads.ResourceRequestPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.EditLockPayload.ID, DomainPayloads.EditLockPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.ResourceListRequestPayload.ID, DomainPayloads.ResourceListRequestPayload.CODEC);
        // 预览贴图请求（用字体/改清晰度/改描边 → 服务端现画一张）
        PayloadTypeRegistry.playC2S().register(DomainPayloads.PreviewTextureRequestPayload.ID, DomainPayloads.PreviewTextureRequestPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.SyncPayload.ID, DomainPayloads.SyncPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.ResourceResponsePayload.ID, DomainPayloads.ResourceResponsePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.EditLockAckPayload.ID, DomainPayloads.EditLockAckPayload.CODEC);
        // 锁状态定向下发（只发给对该领域有权限的在线玩家）
        PayloadTypeRegistry.playS2C().register(DomainPayloads.EditLockStatePayload.ID, DomainPayloads.EditLockStatePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.ResourceListPayload.ID, DomainPayloads.ResourceListPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.RestrictStatusPayload.ID, DomainPayloads.RestrictStatusPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.ResourceUploadAckPayload.ID, DomainPayloads.ResourceUploadAckPayload.CODEC);
        // /domain settings：服务端通知客户端打开某领域的参数设置界面
        PayloadTypeRegistry.playS2C().register(DomainPayloads.OpenDomainSettingsPayload.ID, DomainPayloads.OpenDomainSettingsPayload.CODEC);

        // ===== 清单同步协议（按需加载）：第三步先只注册类型，第四/五步接处理逻辑 =====
        PayloadTypeRegistry.playC2S().register(DomainPayloads.ManifestReportPayload.ID, DomainPayloads.ManifestReportPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.AreaRequestPayload.ID, DomainPayloads.AreaRequestPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.DetailRequestPayload.ID, DomainPayloads.DetailRequestPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(DomainPayloads.MyListRequestPayload.ID, DomainPayloads.MyListRequestPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.DomainDataPayload.ID, DomainPayloads.DomainDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.DetailResponsePayload.ID, DomainPayloads.DetailResponsePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DomainPayloads.MyListPayload.ID, DomainPayloads.MyListPayload.CODEC);
    }

    /** 注册服务端接收处理器（在共同入口调用）。 */
    public static void registerServerReceivers() {
        // 创建/更新领域
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.CreateUpdatePayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        try {
                            Domain domain = Domain.fromNetworkJson(payload.json());
                            if (domain == null) return;
                            if (domain.owner == null) {
                                domain.owner = player.getUuid();
                            }
                            // 区分创建与更新：
                            // 已存在（同 id）→ 更新参数/形状（排除自身重叠校验）
                            // 不存在 → 新建（含重叠/数量校验）
                            DomainStorage storage = DomainService.getStorage(world);
                            String error;
                            boolean isCreate = storage.get(domain.id) == null;
                            if (!isCreate) {
                                // 更新：创建者全部权限；被分享者（grantedPlayers）除"删除/再分享"外全部权限（可改形状/名字/样式）
                                // 单机（含局域网房主）：放行，可调整所有领域（如他人存档里的领域）
                                Domain existing = storage.get(domain.id);
                                // 单机/局域网房主判定：IntegratedServer 属于客户端类（服务端加载不到），
                            // 改用 MinecraftServer.isSingleplayer()（集成服务端成立时恒为 true，等价）
                            boolean isLocalServer = world.getServer() != null && world.getServer().isSingleplayer();
                                if (!isLocalServer) {
                                    String permErr = DomainService.validateUpdatePermission(existing, domain, player.getUuid());
                                    if (permErr != null) {
                                        System.err.println("[BBD] 拒绝更新领域：" + permErr + " " + domain.id);
                                        notifySaveError(player, permErr);
                                        return;
                                    }
                                }
                                error = DomainService.updateDomain(world, domain, payload.changeMask());
                            } else {
                                // 归属/维度以服务端为准：客户端若漏填 owner/dimension，
                                // 该领域会被当成"别人的无权限领域"（☆）或按维度同步不到。
                                domain.owner = player.getUuid();
                                if (domain.dimension == null || domain.dimension.isEmpty()) {
                                    domain.dimension = world.getRegistryKey().getValue().toString();
                                }
                                error = DomainService.createDomain(world, domain.owner, domain);
                            }
                            if (error == null) {
                                com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 保存领域成功: name="
                                        + domain.name + " id=" + domain.id + " owner=" + domain.owner
                                        + " 维度=" + domain.dimension + " 矩形数="
                                        + (domain.shape == null ? 0 : domain.shape.size())
                                        + " updatedAt=" + domain.updatedAt
                                        + " 字体=" + (domain.textConfig == null ? "-" : domain.textConfig.selectedFont)
                                        + " 背景=" + (domain.backgroundConfig == null ? "-" : domain.backgroundConfig.selectedImage)
                                        + " 音效=" + (domain.soundConfig == null ? "-" : domain.soundConfig.selectedSound));
                                // 先清理无引用资源（全局引用）、生成字体贴图，再推送——保证玩家收到时贴图已就绪
                                cleanupSharedResourcesOnce(world.getServer());
                                syncDomainFontTextures(world);
                                // 清单按需同步：只推给范围内的玩家（参数可能变了 → 带完整参数）
                                pushDomainChange(world, domain, true);

                            } else {
                                com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 保存领域失败: name="
                                        + domain.name + " id=" + domain.id + " 原因=" + error
                                        + " 新建=" + isCreate);
                                System.err.println("[BBD] 领域保存被拒：" + error);
                                // ① 告诉玩家为什么失败（以前只写日志，玩家以为是卡了）
                                notifySaveError(player, error);
                                // ② 让客户端本地状态回到"服务的真实情况"：
                                //    · 新建失败 → 服务端没有这个领域 → 通知客户端撤掉（否则看着成功，重进才消失）
                                //    · 更新失败 → 把服务端当前的真实数据推回去，覆盖本地被改的形状
                                if (isCreate) {
                                    sendDomainData(player, new ArrayList<>(), List.of(domain.id));
                                } else {
                                    Domain real = storage.get(domain.id);
                                    if (real != null) {
                                        sendDomainData(player,
                                                List.of(new ManifestJson.Item(real, true)), new ArrayList<>());
                                    }
                                }
                            }
                        } catch (Exception e) {
                            System.err.println("[BBD] CreateUpdatePayload JSON 解析失败：" + e.getMessage());
                            e.printStackTrace();
                        }
                    });
                });

        // 删除领域（仅创建者可删；自然领域不可删）
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.DeletePayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        DomainStorage storage = DomainService.getStorage(world);
                        Domain existing = storage.get(payload.id());
                        if (existing == null) return;
                        // 权限校验：只有创建者能删除（自然领域 owner 为 null 不可删）
                        // 单机（含局域网房主）：放行，可删除所有领域
                        // 单机/局域网房主判定（不能引用 IntegratedServer：那是客户端类）
                        boolean isLocalServer = world.getServer() != null && world.getServer().isSingleplayer();
                        if (!isLocalServer && (existing.owner == null || !existing.owner.equals(player.getUuid()))) {
                            System.err.println("[BBD] 拒绝删除领域（非创建者）" + payload.id());
                            return;
                        }
                        DomainService.deleteDomain(world, payload.id());
                        // 先清理资源（全局引用）与贴图，再推送——保证收到通知的玩家看到一致状态
                        cleanupSharedResourcesOnce(world.getServer());
                        syncDomainFontTextures(world);
                        // 清单按需同步：范围内的玩家收到 deletedIds
                        pushDomainDelete(world, existing);

                    });
                });

        // 请求全量同步（进世界时）
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.RequestSyncPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        // 只下发领域列表，不补全贴图生成：
                        // 贴图在保存领域时生成（见 CreateUpdate 处理），进世界只需同步列表，
                        // 缺的贴图由多人按需下载 / 单机随存档自带，无需在此生成。
                        sendSyncToPlayer(world, player);
                    });
                });

        // ===== 清单按需同步（第四步：服务端接收） =====

        // 进服上报：客户端把本地清单的 [id, updatedAt] 报上来，建表（只记不发）
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.ManifestReportPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    player.getEntityWorld().getServer().execute(() -> {
                        java.util.Map<UUID, Long> reported = ManifestJson.decodeReport(payload.json());
                        com.example.darksoulsstylepatch.domain.server.DomainManifestTable
                                .replaceReport(player.getUuid(), reported);

                        // 【对账】客户端报上来的 id，如果所有维度都查不到 → 必然已被删除 → 立刻通知删掉。
                        // 兜住"删除时该玩家不在线 / 通知漏发"的情况（进服时补一次）。
                        java.util.List<UUID> missing = new java.util.ArrayList<>();
                        for (UUID id : reported.keySet()) {
                            if (!existsInAnyWorld(player.getEntityWorld().getServer(), id)) missing.add(id);
                        }
                        if (!missing.isEmpty()) {
                            sendDomainData(player, new java.util.ArrayList<>(), missing);
                            for (UUID id : missing) {
                                com.example.darksoulsstylepatch.domain.server.DomainManifestTable
                                        .remove(player.getUuid(), id);
                            }
                        }
                        com.example.darksoulsstylepatch.util.BbdLog.diag(
                                "[BBD-DIAG] 收到清单上报: 玩家=" + player.getName().getString()
                                        + " 条数=" + reported.size() + " 对账删除=" + missing.size());
                    });
                });

        // 区域请求：进服 / 切维度时请求周围领域。
        // **先清账本**：客户端此时已经清空内存，账本若还记着"他有"就会跳过发送 → 永远收不到。
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.AreaRequestPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        DomainManifestTable.replaceReport(player.getUuid(), new java.util.HashMap<>());
                        pushAreaTo(player);
                        // 记下位置，避免移动检测紧接着又推一次
                        DomainManifestTable.updatePos(player);
                        BbdLog.diag("[BBD-DIAG] 区域请求: 玩家=" + player.getName().getString()
                                + " 已清账本并重发");
                    });
                });

        // 详情请求：进领域且本地没有参数
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.DetailRequestPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        Domain d = DomainService.getStorage(world).get(payload.domainId());
                        if (d == null) {
                            ServerPlayNetworking.send(player, new DomainPayloads.DetailResponsePayload(
                                    payload.domainId(), false, ""));
                            com.example.darksoulsstylepatch.util.BbdLog.diag(
                                    "[BBD-DIAG] 详情请求: 领域已不存在 id=" + shortId(payload.domainId()));
                            return;
                        }
                        ServerPlayNetworking.send(player, new DomainPayloads.DetailResponsePayload(
                                payload.domainId(), true, d.toNetworkJson(false)));
                        com.example.darksoulsstylepatch.domain.server.DomainManifestTable
                                .put(player.getUuid(), d.id, d.updatedAt);
                        com.example.darksoulsstylepatch.util.BbdLog.diag(
                                "[BBD-DIAG] 详情下发: name=" + d.name + " → " + player.getName().getString());
                    });
                });

        // 我的列表：打开设置界面时请求（我创建的 + 授权给我的，含 editingBy）
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.MyListRequestPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        UUID me = player.getUuid();
                        // 单机 / 局域网房主 / op≥2 → 该维度全部领域；
                        // 普通玩家 → 只返回"我创建的 + 授权给我的"。
                        boolean moderator = isLocalOrModerator(player);
                        List<Domain> out = new ArrayList<>();
                        for (Domain d : DomainService.getStorage(world).getAll()) {
                            if (d == null || d.owner == null) continue;
                            if (moderator) {
                                out.add(d);
                                continue;
                            }
                            boolean owned = d.owner.equals(me);
                            boolean granted = d.grantedPlayers != null && d.grantedPlayers.contains(me);
                            if (owned || granted) out.add(d);
                        }
                        ServerPlayNetworking.send(player,
                                new DomainPayloads.MyListPayload(ManifestJson.encodeMyList(out)));
                        com.example.darksoulsstylepatch.util.BbdLog.diag(
                                "[BBD-DIAG] 我的列表: 玩家=" + player.getName().getString()
                                        + " 条数=" + out.size() + " 管理员视角=" + moderator);
                    });
                });

        // 编辑锁申请/释放
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.EditLockPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        try {
                            DomainStorage storage = DomainService.getStorage(world);
                            Domain existing = storage.get(payload.domainId());
                            if (existing == null) return;
                            // 单机/局域网房主判定：IntegratedServer 属于客户端类（服务端加载不到），
                            // 改用 MinecraftServer.isSingleplayer()（集成服务端成立时恒为 true，等价）
                            boolean isLocalServer = world.getServer() != null && world.getServer().isSingleplayer();
                            if (payload.acquire()) {
                                if (isLocalServer) {
                                    // 单机/局域网房主：放行（与既有"可改他人存档领域"一致）
                                    existing.editingBy = player.getUuid();
                                    storage.add(existing);
                                } else {
                                    String err = DomainService.acquireEditLock(world, existing, player.getUuid());
                                    if (err != null) {
                                        String lockerName = existing.editingBy != null
                                                ? serverPlayerName(world, existing.editingBy) : "";
                                        ServerPlayNetworking.send(player,
                                                new DomainPayloads.EditLockAckPayload(payload.domainId(), false, lockerName));
                                        return;
                                    }
                                }
                                pushLockState(world, existing);
                                ServerPlayNetworking.send(player,
                                        new DomainPayloads.EditLockAckPayload(payload.domainId(), true, ""));
                            } else {
                                if (isLocalServer) {
                                    existing.editingBy = null;
                                    storage.add(existing);
                                } else {
                                    DomainService.releaseEditLock(world, existing, player.getUuid());
                                }
                                pushLockState(world, existing);
                            }
                        } catch (Exception e) {
                            System.err.println("[BBD] 编辑锁处理失败：" + e.getMessage());
                        }
                    });
                });

        // 资源上传（客户端保存领域时上传引用的自定义文件，分块拼装）
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.ResourceUploadPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        try {
                            // 限制模式：服务端关闭玩家自定义文件上传通道（收包端直接拒绝）
                            if (com.example.darksoulsstylepatch.domain.server.DomainServerConfig.restrictActiveForServer(
                                    world.getServer())) {
                                // 一个文件会被切成很多块，只在第一块时记一行 + 回一次执，避免把日志刷爆
                                if (payload.chunkIndex() == 0) {
                                    System.out.println("[BBD] 限制模式已拒绝玩家上传：type=" + payload.type()
                                            + " name=" + payload.name() + " player=" + player.getName().getString());
                                    ServerPlayNetworking.send(player, new DomainPayloads.ResourceUploadAckPayload(
                                            payload.type(), payload.name(), false, "restrict"));
                                }
                                return;
                            }
                            // 上传限频：挡"海量名字各发一块"这类刷流量/占内存的行为（正常上传完全够用）
                            if (!allowUpload(player.getUuid())) {
                                if (payload.chunkIndex() == 0) {
                                    System.out.println("[BBD] 上传过于频繁，已忽略：player="
                                            + player.getName().getString() + " name=" + payload.name());
                                }
                                return;
                            }
                            boolean saved = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.saveChunk(
                                    world, payload.type(), payload.name(),
                                    payload.chunkIndex(), payload.totalChunks(), payload.content(), player.getUuid());
                            // 回执只在最后一块发：成功 → 客户端才把该文件记入"已上传"；
                            // 失败（配额/规格不符等）→ 客户端不记账，以后会自动重传
                            if (payload.chunkIndex() == payload.totalChunks() - 1) {
                                java.util.List<com.example.darksoulsstylepatch.domain.server.DomainUploadRegistry.EvictedInfo> evicted =
                                        com.example.darksoulsstylepatch.domain.server.DomainResourceStore.takeLastEvicted();
                                String reason = "";
                                if (!saved) {
                                    String r = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.takeLastUploadReject();
                                    reason = r != null ? r : "quota";
                                }
                                ServerPlayNetworking.send(player, new DomainPayloads.ResourceUploadAckPayload(
                                        payload.type(), payload.name(), saved, reason));
                                // 配额淘汰了旧文件 → 通知上传者清掉对应"已上传指纹"，下次保存会重新上传
                                for (com.example.darksoulsstylepatch.domain.server.DomainUploadRegistry.EvictedInfo ev : evicted) {
                                    ServerPlayNetworking.send(player, new DomainPayloads.ResourceUploadAckPayload(
                                            ev.type, ev.name, false, "evicted"));
                                }
                            }
                        } catch (Exception e) {
                            System.err.println("[BBD] 服务端保存领域资源失败：" + e.getMessage());
                            if (payload.chunkIndex() == payload.totalChunks() - 1) {
                                try {
                                    ServerPlayNetworking.send(player, new DomainPayloads.ResourceUploadAckPayload(
                                            payload.type(), payload.name(), false, "error"));
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    });
                });

        // 资源请求（客户端进领域时缺失才请求，分块下发）
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.ResourceRequestPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        try {
                            // 简单限频：每玩家每秒最多 N 个资源请求，防恶意刷（正常进领域一次请求数个文件，不受影响）
                            if (!allowDownload(player.getUuid())) {
                                System.out.println("[BBD] 资源请求过于频繁，已忽略：player="
                                        + player.getName().getString() + " name=" + payload.name());
                                return;
                            }
                            // 按"来源"下发，两者互不串：
                            // - 资源库来源：只取 server_lib 当前文件（服主替换同名文件后立即生效，无需哈希）；
                            // - 本地来源：只取玩家上传存储，并按引用哈希校验（不符则拒发，避免同名串号）。
                            byte[][] chunks;
                            String source;
                            if (payload.fromLibrary()) {
                                java.io.File libFile = com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.fileOf(
                                        payload.type(), payload.name());
                                chunks = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.readChunksFromFile(libFile, CHUNK_SIZE);
                                source = "资源库";
                            } else {
                                // 按 (名字+上传者) 精确定位该引用那一份（同名共存：绝不串到别人的同名文件）
                                chunks = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.readChunks(
                                        world, payload.type(), payload.name(), CHUNK_SIZE, payload.expectedHash(),
                                        payload.owner());
                                source = "上传存储";
                            }
                            if (chunks == null) {
                                System.out.println("[BBD] 服务器无资源可下发：type=" + payload.type() + " name=" + payload.name());
                                // [诊断] 区分"文件被删"和"名字对不上"：把目录内容打出来
                                if (payload.type() == DomainPayloads.ResourceType.FONT_TEXTURE) {
                                    // 专用服务器画不出贴图时给玩家一句提示（内部有 5 分钟节流；正常时一声不吭）
                                    com.example.darksoulsstylepatch.domain.util.ServerLwjglBootstrap
                                            .notifyPlayerIfBroken(player);
                                    try {
                                        java.io.File dir = new java.io.File(
                                                com.example.darksoulsstylepatch.domain.server.DomainResourceStore
                                                        .getResourceRoot(world), "fonts");
                                        java.io.File[] fs = dir.listFiles();
                                        java.util.Arrays.sort(fs == null ? new java.io.File[0] : fs,
                                                (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                                        StringBuilder sb = new StringBuilder();
                                        int n = 0;
                                        if (fs != null) {
                                            for (java.io.File f : fs) {
                                                if (!f.isFile()) continue;
                                                if (n >= 10) break;
                                                if (n > 0) sb.append(", ");
                                                sb.append(f.getName()).append("(").append(f.length()).append("B)");
                                                n++;
                                            }
                                        }
                                        System.out.println("[BBD-DIAG] 贴图目录排查: dir="
                                                + (dir == null ? "null" : dir.getAbsolutePath())
                                                + " 存在=" + (dir != null && dir.isDirectory())
                                                + " 文件数=" + (fs == null ? -1 : fs.length)
                                                + " 期望=" + payload.name() + ".png"
                                                + " owner=" + (payload.owner() == null ? "null" : "\"" + payload.owner() + "\"")
                                                + " hash=" + (payload.expectedHash() == null ? "null" : "\"" + payload.expectedHash() + "\"")
                                                + " 实际(前10)=" + sb);
                                    } catch (Exception ignored) {
                                    }
                                }
                                // 规格四：**用字体就现画**。字体贴图不存在时（限制模式清理过 / 旧数据 / 从未生成）
                                // 不能就这么回"没有"——先按 md5 反查领域并补画一张；客户端收到"暂缺"后会自动重试
                                // （最多 8 次、每秒一次），画好即可拿到并显示。
                                if (payload.type() == DomainPayloads.ResourceType.FONT_TEXTURE) {
                                    requestFontTextureRegeneration(world, payload.name());
                                }
                                ServerPlayNetworking.send(player,
                                        new DomainPayloads.ResourceResponsePayload(payload.type(), payload.name(), 0, 1, new byte[0], false, payload.owner()));
                                return;
                            }
                            System.out.println("[BBD] 服务器下发资源（来源=" + source + "）：type=" + payload.type()
                                    + " name=" + payload.name() + " chunks=" + chunks.length);
                            for (int i = 0; i < chunks.length; i++) {
                                ServerPlayNetworking.send(player,
                                        new DomainPayloads.ResourceResponsePayload(
                                                payload.type(), payload.name(), i, chunks.length, chunks[i], true, payload.owner()));
                            }
                        } catch (Exception e) {
                            System.err.println("[BBD] 服务端读取领域资源失败：" + e.getMessage());
                        }
                    });
                });

        // 预览贴图请求（C2S）：用字体 / 改清晰度 / 改描边 → 服务端**现画一张**（规格四：用字体就现画）
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.PreviewTextureRequestPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        try {
                            DomainPayloads.PreviewTextureRequest req;
                            try {
                                req = GSON.fromJson(payload.json(), DomainPayloads.PreviewTextureRequest.class);
                            } catch (Exception e) {
                                return;
                            }
                            if (req == null || req.domainId == null || req.display == null || req.font == null) return;
                            if (req.font.isEmpty() || "默认".equals(req.font)) return;
                            // 防高频：同一玩家 1 秒最多受理一次预览请求（客户端拖滑块本身已有 400ms 防抖，这里兜恶意刷）
                            if (!allowPreviewRequest(player.getUuid())) return;
                            // 权限（常识）：只受理"自己拥有的领域"；管理员（op 2 级）可受理有权限编辑的领域
                            Domain target = null;
                            for (Domain d : DomainService.getStorage(world).getAll()) {
                                if (d != null && d.id != null && d.id.toString().equals(req.domainId)) {
                                    target = d;
                                    break;
                                }
                            }
                            // 权限：请求只能来自"玩家自己的领域设置界面"（玩家在界面里只能打开自己/有权限的领域），
                            // 所以这里**不额外拒绝**——领域还没保存（new 领域、服务端列表里还没有）也必须能画，
                            // 否则"玩家端新建的领域"永远拿不到贴图。找到领域时顺手校验归属，找不到就照画。
                            if (target != null && target.owner != null && !target.owner.equals(player.getUuid())
                                    && target.owner != null && player.getUuid() != null) {
                                // 极少见：领域不是自己的（理论进不来这个界面）→ 记一行，仍按客户端参数画（库字体才被允许）
                                System.out.println("[BBD] 预览贴图请求：领域不属于该玩家（按客户端参数处理）：player="
                                        + player.getName().getString() + " domain=" + req.display);
                            }
                            int res = Math.max(1, Math.min(req.resolution, 20));
                            int outline = Math.max(0, Math.min(req.outline, 10));
                            // 找字体文件：资源库 → server_lib；本地 → 上传存储（该上传者）→ 房主本机兜底
                            java.io.File fontFile;
                            if (req.fromLibrary) {
                                fontFile = com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.fileOf(
                                        DomainPayloads.ResourceType.FONT, req.font);
                            } else {
                                java.io.File uploadedFontsDir =
                                        com.example.darksoulsstylepatch.domain.server.DomainResourceStore.getUploadedFontsDir(world);
                                fontFile = findUploadedFontFile(world, uploadedFontsDir, req.font, req.uploader);
                                if (fontFile == null) {
                                    // 房主本机兜底：单人 / 局域网房主时客户端与服务端同进程，
                                    // 房主把自己的字体放在 config/better-biome-display/fonts/ 里即可用。
                                    // ⚠️ 这里**不能**再调客户端的 findClientResource —— 专用服务器会 NoClassDefFoundError。
                                    //    直接查同一个目录，行为等价且双端安全。
                                    fontFile = com.example.darksoulsstylepatch.domain.util.ServerFontTextureService
                                            .findFontInDir(new java.io.File(
                                                            net.fabricmc.loader.api.FabricLoader.getInstance()
                                                                    .getGameDir().toFile(),
                                                            "config/better-biome-display/fonts"),
                                                    req.font);
                                }
                            }
                            if (fontFile == null || !fontFile.isFile()
                                    || !com.example.darksoulsstylepatch.config.ResourceValidator.isFontUsable(fontFile)) {
                                System.out.println("[BBD] 预览贴图跳过（字体不可用）：字体=" + req.font
                                        + " 来源=" + (req.fromLibrary ? "资源库" : "本地")
                                        + " player=" + player.getName().getString());
                                return;
                            }
                            String texName = com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.textureNameFor(
                                    req.display, req.font, req.uploader == null ? "" : req.uploader,
                                    req.fromLibrary, res, outline);
                            java.io.File fontTexDir = new java.io.File(
                                    world.getServer().getSavePath(net.minecraft.util.WorldSavePath.ROOT).toFile(),
                                    "better-biome-display/fonts");
                            com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.enqueuePreviewFontTexture(
                                    texName, fontTexDir, fontFile, req.display, res, outline, player.getUuid());
                        } catch (Exception e) {
                            System.err.println("[BBD] 处理预览贴图请求失败：" + e.getMessage());
                        }
                    });
                });

        // 资源库清单请求（客户端打开领域设置界面时拉取 server_lib 元数据，仅元数据、限频）
        ServerPlayNetworking.registerGlobalReceiver(DomainPayloads.ResourceListRequestPayload.ID,
                (payload, context) -> {
                    ServerPlayerEntity player = context.player();
                    ServerWorld world = player.getEntityWorld();
                    world.getServer().execute(() -> {
                        try {
                            if (!allowListRequest(player.getUuid(), payload.type())) {
                                return; // 同类型 1 秒内重复请求：忽略（客户端下次打开界面会再拉）
                            }
                            String json = libraryListJson(payload.type());
                            ServerPlayNetworking.send(player, new DomainPayloads.ResourceListPayload(payload.type(), json));
                        } catch (Exception e) {
                            System.err.println("[BBD] 下发资源库清单失败：" + e.getMessage());
                        }
                    });
                });

        // 玩家进服：下发当前限制模式状态（客户端据此决定是否给出"本地文件其他玩家可能看不到"提示）
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            try {
                ServerPlayNetworking.send(handler.getPlayer(),
                        new DomainPayloads.RestrictStatusPayload(
                                com.example.darksoulsstylepatch.domain.server.DomainServerConfig.isRestrictMode()));
            } catch (Exception ignored) {
            }
        });
    }

    /** 预览贴图请求限频：同一玩家 1 秒最多受理一次。 */
    private static final java.util.Map<java.util.UUID, Long> PREVIEW_REQ_LAST = new java.util.HashMap<>();

    private static boolean allowPreviewRequest(java.util.UUID playerId) {
        if (playerId == null) return false;
        long now = System.currentTimeMillis();
        Long last = PREVIEW_REQ_LAST.get(playerId);
        if (last != null && now - last < 1000L) return false;
        PREVIEW_REQ_LAST.put(playerId, now);
        return true;
    }

    /** 找"某上传者名下的字体文件"（本地来源预览用；同名共存：不串到别人的同名文件）。 */
    private static java.io.File findUploadedFontFile(ServerWorld world, java.io.File dir, String fontName, String uploader) {
        if (dir == null || fontName == null) return null;
        java.io.File[] files = dir.listFiles();
        if (files == null) return null;
        for (java.io.File f : files) {
            if (!f.isFile()) continue;
            String logical = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.logicalNameOf(f.getName());
            if (!fontName.equalsIgnoreCase(logical)) continue;
            if (uploader != null && !uploader.isEmpty()) {
                String hash = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.hashOfStoredName(f.getName());
                java.util.UUID owner = com.example.darksoulsstylepatch.domain.server.DomainUploadRegistry.ownerOfFile(
                        world, DomainPayloads.ResourceType.FONT, logical, hash);
                if (owner == null || !owner.toString().equals(uploader)) continue;
            }
            return f;
        }
        return null;
    }

    /** 向全服在线玩家广播限制模式状态（开关切换时由指令调用）。 */
    public static void broadcastRestrictStatus(net.minecraft.server.MinecraftServer server) {
        if (server == null) return;
        boolean on = com.example.darksoulsstylepatch.domain.server.DomainServerConfig.isRestrictMode();
        for (net.minecraft.server.network.ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            try {
                ServerPlayNetworking.send(p, new DomainPayloads.RestrictStatusPayload(on));
            } catch (Exception ignored) {
            }
        }
    }

    // ========== 面向普通玩家的清单/下载接口限频 ==========

    /** 每个玩家+类型最近一次清单请求时间（服务端线程访问，无并发）。 */
    private static final java.util.Map<String, Long> LAST_LIST_REQUEST_MS = new java.util.HashMap<>();
    /** 每玩家下载请求滑动窗口：[窗口起始秒, 本窗口已计数]（服务端线程访问，无并发）。 */
    private static final java.util.Map<UUID, long[]> DOWNLOAD_WINDOW = new java.util.HashMap<>();
    /** 每玩家每秒最多下载请求数（进领域一次通常请求数个文件，留足余量）。 */
    private static final int DOWNLOAD_MAX_PER_SECOND = 8;

    /** 清单限频：同一玩家对同一类型 1 秒内只响应一次（不同类型互不影响；进领域刷新多个类型时都能拿到）。 */
    private static boolean allowListRequest(UUID playerId, DomainPayloads.ResourceType type) {
        long now = System.currentTimeMillis();
        String key = playerId + "/" + (type == null ? "" : type.name());
        Long last = LAST_LIST_REQUEST_MS.get(key);
        if (last != null && now - last < 1000L) return false;
        LAST_LIST_REQUEST_MS.put(key, now);
        return true;
    }

    /** 上传滑动窗口：[窗口起始秒, 本窗口已收块数]（服务端线程访问，无并发）。 */
    private static final java.util.Map<UUID, long[]> UPLOAD_WINDOW = new java.util.HashMap<>();
    /** 每玩家每秒最多接收的上传块数（正常一个 20MB 文件 = 320 块，这里留足余量，只挡异常洪峰）。 */
    private static final int UPLOAD_MAX_CHUNKS_PER_SECOND = 3000;

    /** 上传限频：每玩家每秒最多 UPLOAD_MAX_CHUNKS_PER_SECOND 块（挡"海量名字刷块"占内存）。 */
    private static boolean allowUpload(UUID playerId) {
        long nowSec = System.currentTimeMillis() / 1000L;
        long[] w = UPLOAD_WINDOW.get(playerId);
        if (w == null) {
            w = new long[]{nowSec, 0L};
        } else if (w[0] != nowSec) {
            w[0] = nowSec;
            w[1] = 0L;
        }
        if (w[1] >= UPLOAD_MAX_CHUNKS_PER_SECOND) return false;
        w[1]++;
        UPLOAD_WINDOW.put(playerId, w);
        return true;
    }

    /** 下载限频：每玩家每秒最多 DOWNLOAD_MAX_PER_SECOND 个请求。 */
    private static boolean allowDownload(UUID playerId) {
        long nowSec = System.currentTimeMillis() / 1000L;
        long[] w = DOWNLOAD_WINDOW.get(playerId);
        if (w == null) {
            w = new long[]{nowSec, 0L};
        } else if (w[0] != nowSec) {
            w[0] = nowSec;
            w[1] = 0L;
        }
        if (w[1] >= DOWNLOAD_MAX_PER_SECOND) return false;
        w[1]++;
        DOWNLOAD_WINDOW.put(playerId, w);
        return true;
    }

    /** 构造资源库某类型的清单 JSON：[{"name":...},{"size":...},{"hash":...}]。 */
    private static String libraryListJson(DomainPayloads.ResourceType type) {
        java.util.List<String> names = com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.listNames(type);
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (String name : names) {
            java.io.File f = com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.fileOf(type, name);
            if (f == null) continue;
            if (!first) sb.append(",");
            first = false;
            sb.append("{\"name\":").append(quoteJson(name))
                    .append(",\"size\":").append(f.length())
                    .append(",\"hash\":").append(quoteJson(
                            com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.md5(f)))
                    .append("}");
        }
        sb.append("]");
        return sb.toString();
    }

    private static String quoteJson(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }

    /**
     * 发送当前维度领域列表给单个玩家。
     * 注意：HUD 渲染需要所有领域（他人进入能看到），但参数切换表/设置界面
     * 只显示自己创建或有权限的领域（在客户端 UI 层过滤）。故此处下发全量。
     */
    private static void sendSyncToPlayer(ServerWorld world, ServerPlayerEntity player) {
        List<Domain> all = DomainService.getStorage(world).getAll();
        String json = domainsToJson(all);
        ServerPlayNetworking.send(player, new DomainPayloads.SyncPayload(json));
        // 补发当前锁状态：只发该玩家有权限的领域，否则刚进服看不到谁在编辑
        for (Domain d : all) {
            if (d == null || d.id == null || d.editingBy == null) continue;
            if (!canSeeLock(player, d)) continue;
            ServerPlayNetworking.send(player, new DomainPayloads.EditLockStatePayload(
                    d.id, true, d.editingBy.toString(),
                    serverPlayerName(world, d.editingBy)));
        }
    }

    /**
     * 把某领域的锁状态推给"有权限的在线玩家"。
     * 无权限玩家一个字节都收不到 —— 这是"锁状态不泄露给无关玩家"的关键。
     */
    private static void pushLockState(ServerWorld world, Domain domain) {
        if (domain == null || domain.id == null) return;
        boolean locked = domain.editingBy != null;
        String lockerUuid = locked ? domain.editingBy.toString() : "";
        String lockerName = locked ? serverPlayerName(world, domain.editingBy) : "";
        if (lockerName == null) lockerName = "";
        boolean diag = com.example.darksoulsstylepatch.util.BbdLog.isDiagEnabled();
        StringBuilder receivers = diag ? new StringBuilder() : null;
        for (ServerPlayerEntity p : world.getPlayers()) {
            if (!canSeeLock(p, domain)) continue;
            ServerPlayNetworking.send(p, new DomainPayloads.EditLockStatePayload(
                    domain.id, locked, lockerUuid, lockerName));
            if (receivers != null) {
                if (receivers.length() > 0) receivers.append(", ");
                receivers.append(p.getName().getString());
            }
        }
        if (diag) {
            com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 锁状态推送: 领域="
                    + domain.name + "#" + shortId(domain.id)
                    + " locked=" + locked
                    + " 持锁者=" + (lockerName.isEmpty() ? "-" : lockerName)
                    + " 接收者=[" + (receivers == null ? "" : receivers) + "]");
        }
    }

    /** 日志用：UUID 前 8 位。 */
    /** 日志用短 id（DomainClientNetwork 也用，故为 public）。 */
    public static String shortId(UUID id) {
        if (id == null) return "?";
        String s = id.toString();
        return s.length() >= 8 ? s.substring(0, 8) : s;
    }

    /** 把某领域的锁状态单独发给一个玩家（分享刚生效时补发，避免他要重进才看得到）。 */
    public static void pushLockStateTo(ServerWorld world, Domain domain, ServerPlayerEntity player) {
        if (world == null || domain == null || domain.id == null || player == null) return;
        boolean locked = domain.editingBy != null;
        String lockerUuid = locked ? domain.editingBy.toString() : "";
        String lockerName = locked ? serverPlayerName(world, domain.editingBy) : "";
        if (lockerName == null) lockerName = "";
        ServerPlayNetworking.send(player, new DomainPayloads.EditLockStatePayload(
                domain.id, locked, lockerUuid, lockerName));
        com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 锁状态推送(单人): 领域="
                + domain.name + "#" + shortId(domain.id)
                + " locked=" + locked
                + " 持锁者=" + (lockerName.isEmpty() ? "-" : lockerName)
                + " → " + player.getName().getString());
    }

    /** 玩家是否有资格知道该领域的锁状态：主人 / 被授权 / op≥2（MODERATORS）。 */
    private static boolean canSeeLock(ServerPlayerEntity player, Domain domain) {
        if (domain == null || player == null) return false;
        if (domain.owner == null) return true;
        if (domain.owner.equals(player.getUuid())) return true;
        if (domain.grantedPlayers != null && domain.grantedPlayers.contains(player.getUuid())) return true;
        try {
            net.minecraft.server.MinecraftServer srv = player.getEntityWorld().getServer();
            if (srv == null) return false;
            net.minecraft.command.permission.LeveledPermissionPredicate lvl = srv.getPermissionLevel(
                    new net.minecraft.server.PlayerConfigEntry(player.getGameProfile()));
            if (lvl == null) return false;
            net.minecraft.command.permission.PermissionLevel pl = lvl.getLevel();
            return pl != null && pl.isAtLeast(net.minecraft.command.permission.PermissionLevel.MODERATORS);
        } catch (Exception e) {
            return false;
        }
    }

    /** 玩家下线：释放他在所有维度持有的锁，并把解锁状态推给有权限的其他人。 */
    public static void releaseLocksOnDisconnect(net.minecraft.server.MinecraftServer server, UUID player) {
        if (server == null || player == null) return;
        for (ServerWorld w : server.getWorlds()) {
            DomainStorage storage = DomainService.getStorage(w);
            List<Domain> unlocked = new ArrayList<>();
            for (Domain d : storage.getAll()) {
                if (d != null && d.editingBy != null && d.editingBy.equals(player)) {
                    d.editingBy = null;
                    storage.add(d);
                    unlocked.add(d);
                }
            }
            for (Domain d : unlocked) {
                pushLockState(w, d);
            }
        }
    }

    // ==================== 清单按需同步（第四步：服务端） ====================

    /** 上次移动检测的时间戳（每 2 tick 检查一次即可）。 */
    private static long lastManifestMoveCheckMs = 0L;

    /** 发送一条领域数据包（推送 / 区域响应共用）。 */
    private static void sendDomainData(ServerPlayerEntity player,
                                       List<ManifestJson.Item> items, List<UUID> deletedIds) {
        sendDomainData(player, items, deletedIds, null);
    }

    /**
     * @param removedIds 走远要移出客户端内存的 id（服务端仍有）——客户端只清内存，不删磁盘。
     */
    private static void sendDomainData(ServerPlayerEntity player,
                                       List<ManifestJson.Item> items, List<UUID> deletedIds,
                                       List<UUID> removedIds) {
        if (player == null) return;
        boolean emptyItems = items == null || items.isEmpty();
        boolean emptyDel = deletedIds == null || deletedIds.isEmpty();
        boolean emptyRem = removedIds == null || removedIds.isEmpty();
        if (emptyItems && emptyDel && emptyRem) return;
        ServerPlayNetworking.send(player, new DomainPayloads.DomainDataPayload(
                ManifestJson.encodeDomainData(items, deletedIds, removedIds)));
    }

    /**
     * 给某个玩家补齐"他附近缺的 / 旧的"领域（进服区域请求 & 移动检测共用）。
     *
     * 规则：
     *   没下载过（表里没有）→ 发摘要（withParams=false），进领域时再拉详情
     *   下载过但版本变了   → 发完整（withParams=true），直接更新参数
     *   版本一样           → 跳过
     *
     * **不发 deletedIds**：不在附近 ≠ 被删除（清单需求 7.5 铁律①）。
     * 真删除只由 {@link #pushDomainDelete} 通知范围内的玩家。
     */
    public static void pushAreaTo(ServerPlayerEntity player) {
        if (player == null) return;
        ServerWorld world = player.getEntityWorld();
        if (world == null) return;
        UUID pid = player.getUuid();
        long t0 = System.nanoTime();

        List<Domain> nearby = DomainService.getNearby(world, player.getBlockX(), player.getBlockZ(),
                Math.max(1, DomainManifestTable.AREA_RADIUS / 16));
        java.util.Set<UUID> nearbyIds = new java.util.HashSet<>();
        List<ManifestJson.Item> items = new java.util.ArrayList<>();

        for (Domain d : nearby) {
            if (d == null || d.id == null) continue;
            nearbyIds.add(d.id);
            Long have = DomainManifestTable.versionOf(pid, d.id);
            if (have != null && have == d.updatedAt) continue;
            // **一律带完整参数**：客户端一进加载范围就拿到字体/背景/音效参数，
            // 立刻开始下载，走进领域时资源已就绪（下载逻辑本身不变）。
            boolean withParams = true;
            items.add(new ManifestJson.Item(d, withParams));
            DomainManifestTable.put(pid, d.id, d.updatedAt);
        }

        // 表里那些已经不在本区域的，分两种情况：
        //   服务端还有这个领域 → 只是走远了，静默移出（等他再走近时重新发摘要）
        //   服务端已经没有     → 真的被删了，明确通知客户端删掉（否则远处删掉的领域会永久残留）
        // **查所有维度**：只要在任何一个维度还存在，就说明"只是走远了"，不能当删除通知客户端。
        // 只查当前维度会把别的维度的领域误判成"已删除"，导致客户端删掉本不该删的数据。
        java.util.Set<UUID> existing = new java.util.HashSet<>();
        if (world.getServer() != null) {
            for (ServerWorld w : world.getServer().getWorlds()) {
                for (Domain d : DomainService.getStorage(w).getAll()) {
                    if (d != null && d.id != null) existing.add(d.id);
                }
            }
        }
        List<UUID> deleted = new ArrayList<>();
        List<UUID> removed = new ArrayList<>();
        for (UUID id : DomainManifestTable.knownIds(pid)) {
            if (nearbyIds.contains(id)) continue;
            DomainManifestTable.remove(pid, id);
            if (existing.contains(id)) {
                // 只是走远了（服务端还有）→ 只让客户端移出内存，磁盘保留
                removed.add(id);
            } else {
                // 哪个维度都查不到 → 真删除，连磁盘一起删
                deleted.add(id);
            }
        }

        sendDomainData(player, items, deleted, removed);
        BbdLog.timeIfSlow("服务端区域下发", t0, 5);
        BbdLog.diag("[BBD-DIAG] 区域下发: 玩家=" + player.getName().getString()
                + " 附近=" + nearby.size() + " 本次发=" + items.size()
                + " 已删=" + deleted.size() + " 移出=" + removed.size());
    }

    /**
     * 领域变更推送（新建 / 改名 / 改形状 / 改参数 / 权限变更）。
     *
     * 范围内（包围盒外扩 PUSH_MARGIN）的玩家立即收到；范围外的从表里移除，等他走近再发。
     */
    public static void pushDomainChange(ServerWorld world, Domain domain, boolean withParams) {
        if (world == null || domain == null || domain.id == null) return;
        int sent = 0;
        for (ServerPlayerEntity p : world.getPlayers()) {
            if (DomainManifestTable.isNear(p, domain, DomainManifestTable.PUSH_MARGIN)) {
                sendDomainData(p, List.of(new ManifestJson.Item(domain, withParams)), List.of());
                DomainManifestTable.put(p.getUuid(), domain.id, domain.updatedAt);
                sent++;
            } else {
                DomainManifestTable.remove(p.getUuid(), domain.id);
            }
        }
        BbdLog.diag("[BBD-DIAG] 领域变更推送: name=" + domain.name + "#" + shortId(domain.id)
                + " 带参数=" + withParams + " 接收=" + sent + " 人");
    }

    /**
     * 领域删除推送：**所有维度、所有远近**的在线玩家，只要账本里记着他有这个领域，就立刻通知删除。
     *
     * 以前只通知"范围内"的人，远处玩家收不到 → 客户端内存残留 → 永久幽灵。
     * 先发通知、再清账本条目（顺序不能反，否则下次没法对账）。
     */
    public static void pushDomainDelete(ServerWorld world, Domain domain) {
        if (world == null || domain == null || domain.id == null) return;
        net.minecraft.server.MinecraftServer server = world.getServer();
        if (server == null) return;
        int sent = 0;
        int total = 0;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            total++;
            boolean has = DomainManifestTable.versionOf(p.getUuid(), domain.id) != null;
            if (has) {
                sendDomainData(p, new ArrayList<>(), List.of(domain.id));
                sent++;
            }
            DomainManifestTable.remove(p.getUuid(), domain.id);
        }
        BbdLog.diag("[BBD-DIAG] 领域删除推送: name=" + domain.name + "#" + shortId(domain.id)
                + " 在线=" + total + " 通知=" + sent + " 人（全维度）");
    }

    /**
     * 把保存失败的原因告诉玩家（聊天栏）。
     *
     * 以前这些拒绝只 `System.err.println`，玩家在游戏里什么都看不到，以为界面卡住了。
     */
    private static void notifySaveError(ServerPlayerEntity player, String error) {
        if (player == null || error == null) return;
        try {
            String msg;
            if ("error.too_many_domains".equals(error)) {
                msg = "领域数量已达上限（"
                        + com.example.darksoulsstylepatch.config.ModConfig.domainMaxPerPlayer + " 个）";
            } else if ("error.too_large".equals(error) || "error.selection_too_large".equals(error)) {
                msg = "领域尺寸超过限制（边长最大 "
                        + com.example.darksoulsstylepatch.config.ModConfig.domainMaxEdgeLength + " 格）";
            } else if ("error.too_many_boxes".equals(error)) {
                msg = "领域矩形数量超过限制（最多 "
                        + com.example.darksoulsstylepatch.config.ModConfig.domainMaxBoxes + " 个）";
            } else if ("error.overlap".equals(error)) {
                msg = "领域与已有领域重叠，无法保存";
            } else if ("error.not_found".equals(error)) {
                msg = "领域已不存在（可能已被删除），本次修改没有保存";
            } else if (error.startsWith("error.permission") || error.startsWith("error.not_owner")) {
                msg = "没有修改该领域的权限";
            } else {
                msg = "领域保存失败：" + error;
            }
            player.sendMessage(net.minecraft.text.Text.literal(msg), false);
        } catch (Exception ignored) {
        }
    }

    /**
     * 单机 / 局域网房主 / op≥2 → 参数切换表应显示该维度全部领域。
     *
     * 注意：**开局域网后 `isSingleplayer()` 会变成 false**，所以必须再判断是不是集成服务器，
     * 否则房主会被当成普通玩家，看不到无权限领域。
     */
    private static boolean isLocalOrModerator(ServerPlayerEntity player) {
        if (player == null) return false;
        try {
            ServerWorld w = player.getEntityWorld();
            if (w == null) return false;
            net.minecraft.server.MinecraftServer srv = w.getServer();
            if (srv == null) return false;

            // ① 房主（纯单机时就是自己）→ 无论是否开局域网、是否开作弊，都能看全部。
            //    注意不能用 isSingleplayer()（开局域网后仍为 true，会把所有联机玩家都当成房主）；
            //    也不能引用 IntegratedServer（属于客户端类，专用服务器加载不到）。
            //    改用 MinecraftServer.isHost(GameProfile)：内部比较的就是集成服务端的 hostProfile，
            //    纯服务器没有 hostProfile → 恒为 false，正好符合"专用服务器只认 op"的语义。
            try {
                // 1.21.11 的 isHost 收 PlayerConfigEntry（不是 GameProfile 本身）
                if (srv.isHost(new net.minecraft.server.PlayerConfigEntry(player.getGameProfile()))) return true;
            } catch (Throwable ignored) {
                // isHost 在极端情况下可能抛异常（profile 为空等）→ 当作"不是房主"继续走下一条
            }

            // ② 其他玩家（含局域网里的访客、专用服务器的玩家）→ 看 op 等级
            net.minecraft.command.permission.LeveledPermissionPredicate lvl = srv.getPermissionLevel(
                    new net.minecraft.server.PlayerConfigEntry(player.getGameProfile()));
            if (lvl == null) return false;
            net.minecraft.command.permission.PermissionLevel pl = lvl.getLevel();
            return pl != null && pl.isAtLeast(net.minecraft.command.permission.PermissionLevel.MODERATORS);
        } catch (Exception e) {
            return false;
        }
    }

    /** 该领域 id 是否在任何一个维度里还存在（含 mod 维度）。 */
    private static boolean existsInAnyWorld(net.minecraft.server.MinecraftServer server, UUID id) {
        if (server == null || id == null) return false;
        for (ServerWorld w : server.getWorlds()) {
            if (DomainService.getStorage(w).get(id) != null) return true;
        }
        return false;
    }

    /**
     * 移动检测（每 2 tick 一次）：只对"走过 MOVE_TRIGGER 格 / 换了维度"的玩家查一次附近。
     * 站着不动的玩家在这里只做几次整数比较，不触发任何查询。
     */
    public static void tickManifestMovement(net.minecraft.server.MinecraftServer server) {
        if (server == null) return;
        long now = System.currentTimeMillis();
        if (now - lastManifestMoveCheckMs < 100L) return;
        lastManifestMoveCheckMs = now;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            try {
                // 只对"已经发过清单上报"的玩家推送：旧版客户端不会上报，
                // 这样新协议不会干扰它们（它们继续走原来的全量同步）。
                if (!DomainManifestTable.hasReport(p.getUuid())) continue;
                if (!DomainManifestTable.shouldCheck(p)) continue;
                pushAreaTo(p);
                DomainManifestTable.updatePos(p);
            } catch (Exception e) {
                BbdLog.diag("[BBD-DIAG] 移动检测失败: " + e.getMessage());
            }
        }
    }

    /**
     * 领域列表 → 网络 JSON 数组。
     * **不带 editingBy**：锁状态改由 EditLockStatePayload 定向下发，避免无权限玩家收到。
     */
    public static String domainsToJson(List<Domain> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(list.get(i).toNetworkJson(false));
        }
        sb.append("]");
        return sb.toString();
    }

    /** 网络 JSON 数组 → 领域列表。 */
    public static List<Domain> domainsFromJson(String json) {
        try {
            com.google.gson.JsonArray arr = GSON.fromJson(json, com.google.gson.JsonArray.class);
            List<Domain> list = new ArrayList<>();
            if (arr != null) {
                for (com.google.gson.JsonElement el : arr) {
                    Domain d = Domain.fromNetworkJson(el.toString());
                    if (d != null) list.add(d);
                }
            }
            return list;
        } catch (Exception e) {
            System.err.println("[BBD] domainsFromJson 解析失败：" + e.getMessage());
            return new ArrayList<>();
        }
    }


    /**
     * 服务端按需补画（规格四：**用字体就现画**）：客户端请求的字体贴图在服务端不存在时调用。
     * 用 md5 反查"当前存档里的领域"命中 → 按该领域的字体/参数补画一张（入队，由 tick 逐张生成）。
     * 未命中（例如"还没保存的新参数"）→ 交给预览贴图请求通道处理。
     *
     * @return true = 已安排生成（客户端重试即可拿到）
     */
    public static boolean requestFontTextureRegeneration(ServerWorld world, String texName) {
        try {
            if (world == null || world.getServer() == null || texName == null || texName.isEmpty()) return false;
            List<Domain> all = DomainService.getStorage(world).getAll();
            java.io.File fontTexDir = new java.io.File(
                    world.getServer().getSavePath(net.minecraft.util.WorldSavePath.ROOT).toFile(),
                    "better-biome-display/fonts");
            java.io.File uploadedFontsDir =
                    com.example.darksoulsstylepatch.domain.server.DomainResourceStore.getUploadedFontsDir(world);
            java.io.File serverLibFontsDir = com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.typeDir(
                    DomainPayloads.ResourceType.FONT);
            java.util.Map<String, java.io.File> uploadedFontFiles = new java.util.HashMap<>();
            java.io.File[] fontFiles = uploadedFontsDir == null ? null : uploadedFontsDir.listFiles();
            if (fontFiles != null) {
                for (java.io.File f : fontFiles) {
                    if (!f.isFile()) continue;
                    String logical = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.logicalNameOf(f.getName());
                    String hash = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.hashOfStoredName(f.getName());
                    java.util.UUID owner = com.example.darksoulsstylepatch.domain.server.DomainUploadRegistry.ownerOfFile(
                            world, DomainPayloads.ResourceType.FONT, logical, hash);
                    if (owner != null) uploadedFontFiles.put(logical + "|" + owner, f);
                }
            }
            boolean ok = com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.enqueueMissingFontTexture(
                    fontTexDir, uploadedFontsDir, serverLibFontsDir, uploadedFontFiles, all, texName);
            System.out.println("[BBD] 字体贴图按需补画：" + texName + " → " + (ok ? "已安排生成" : "未匹配到领域（可能是未保存的新参数）"));
            return ok;
        } catch (Exception e) {
            System.err.println("[BBD] 字体贴图按需补画失败：" + e.getMessage());
            return false;
        }
    }

    /** 字体贴图"按需发送"节流计时（每 20 tick = 1 秒检查一次）。 */
    private static int fontTextureDeliverTicks = 0;

    /**
     * 服务端每 tick 调用（内部每秒一次）：把**刚画好的预览贴图按需发给发起请求的那个玩家**（不广播）。
     * 这就是"玩家端切到资源库字体 → 服务端画一份同参数贴图 → 发给对应的玩家端"的收尾一步。
     */
    public static void tickFontTextureDelivery(net.minecraft.server.MinecraftServer server) {
        if (server == null) return;
        if (++fontTextureDeliverTicks < 20) return;
        fontTextureDeliverTicks = 0;
        try {
            java.util.Map<String, java.util.UUID> reqs =
                    com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.previewRequesters();
            if (reqs.isEmpty()) return;
            java.io.File dir = new java.io.File(
                    server.getSavePath(net.minecraft.util.WorldSavePath.ROOT).toFile(), "better-biome-display/fonts");
            for (java.util.Map.Entry<String, java.util.UUID> e : reqs.entrySet()) {
                java.io.File file = new java.io.File(dir, e.getKey() + ".png");
                if (!file.isFile()) continue; // 还没画好 → 下一轮再看
                pushFontTextureTo(server, e.getValue(), e.getKey(), file);
                com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.markPreviewPushed(e.getKey());
            }
        } catch (Exception ignored) {
        }
    }

    /** 把一张字体贴图发给指定玩家（只发给请求它的那个人）。 */
    private static void pushFontTextureTo(net.minecraft.server.MinecraftServer server, java.util.UUID playerId,
                                          String texName, java.io.File file) {
        try {
            if (server == null || playerId == null) return;
            net.minecraft.server.network.ServerPlayerEntity target = server.getPlayerManager().getPlayer(playerId);
            if (target == null) return; // 不在线：不发了（贴图会在 10 分钟无引用后回收）
            byte[][] chunks = com.example.darksoulsstylepatch.domain.server.DomainResourceStore
                    .readChunksFromFile(file, CHUNK_SIZE);
            if (chunks == null) return;
            for (int i = 0; i < chunks.length; i++) {
                ServerPlayNetworking.send(target, new DomainPayloads.ResourceResponsePayload(
                        DomainPayloads.ResourceType.FONT_TEXTURE, texName, i, chunks.length, chunks[i], true, ""));
            }
            System.out.println("[BBD] 字体贴图已按需发给请求者：" + texName + " player=" + target.getName().getString());
        } catch (Exception e) {
            System.err.println("[BBD] 发送字体贴图给请求者失败：" + e.getMessage());
        }
    }

    /**
     * 服务端低频维护（每隔几分钟一次）：为所有维度做一轮
     * "幂等补画缺失贴图 + 回收无引用贴图（含**旧的预览贴图**）"。
     * 预览贴图是"用一下就发出去"的东西，服务端不需要长期囤着——玩家端本地有缓存就够用；
     * 这里按"无引用即删"回收，**已保存领域引用的贴图不会被删**。
     */
    public static void periodicFontTextureMaintenance(net.minecraft.server.MinecraftServer server) {
        if (server == null) return;
        // ① 补画：按维度（每个维度只关心自己的领域）
        for (ServerWorld w : server.getWorlds()) {
            try {
                syncDomainFontTextures(w);
            } catch (Exception ignored) {
            }
        }
        // ② 清理：**全服只做一次**，引用集合取所有维度 —— 资源目录是所有维度共用的，
        //    按单个维度清会误删别的维度的文件（轮到没有领域的维度就把目录清空）。
        try {
            cleanupSharedResourcesOnce(server);
        } catch (Exception ignored) {
        }
    }

    /** 所有维度的领域（清理时用来算"有没有人引用"）。 */
    private static List<Domain> allWorldsDomains(net.minecraft.server.MinecraftServer server) {
        List<Domain> out = new ArrayList<>();
        if (server == null) return out;
        for (ServerWorld w : server.getWorlds()) {
            try {
                out.addAll(DomainService.getStorage(w).getAll());
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /**
     * 全服共享资源清理（贴图 / 上传字体 / 背景 / 音效），**只调用一次**。
     *
     * 判定：不被【任何维度】的领域引用，且文件超过 TTL → 才删。
     */
    private static void cleanupSharedResourcesOnce(net.minecraft.server.MinecraftServer server) {
        if (server == null) return;
        List<Domain> all = allWorldsDomains(server);
        if (all.isEmpty()) {
            // 一个领域都没有：仍然照常清理（全部无引用），交给 TTL 保护刚删的
        }
        ServerWorld main = server.getOverworld();
        if (main == null) return;
        java.io.File fontTexDir = new java.io.File(
                server.getSavePath(net.minecraft.util.WorldSavePath.ROOT).toFile(),
                "better-biome-display/fonts");
        java.io.File uploadedFontsDir = com.example.darksoulsstylepatch.domain.server.DomainResourceStore
                .getUploadedFontsDir(main);
        java.io.File serverLibFontsDir = com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.typeDir(
                DomainPayloads.ResourceType.FONT);
        // 补画列表传空：这里只做清理
        com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.syncFontTextures(
                fontTexDir, uploadedFontsDir, serverLibFontsDir, new ArrayList<>(),
                com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.collectFontTextureNames(all),
                null, true);
        // 上传字体：同样用全局引用
        cleanupUploadedFonts(main, all);
        // 背景 / 音效：全局引用
        cleanupServerResourcesGlobal(main, all);
    }

    /**
     * 单机（IntegratedServer）：保存/删除领域后，为所有领域幂等生成"领域名+字体"贴图存存档 fonts/
     * （已存在则跳过），并清理无引用贴图。纯 CPU（STB 光栅化），在服务端线程安全调用。
     * 多人专用服务器（无 MinecraftClient）自动跳过。
     */
    private static void syncDomainFontTextures(ServerWorld world) {
        try {
            if (world.getServer() == null) return;
            List<Domain> all = DomainService.getStorage(world).getAll();
            java.io.File fontTexDir = new java.io.File(
                    world.getServer().getSavePath(net.minecraft.util.WorldSavePath.ROOT).toFile(),
                    "better-biome-display/fonts");
            // 玩家上传的字体目录（<存档>/better-biome-display/font/）：服务端据此生成贴图，
            // 单机/局域网房主在此目录为空时回退客户端全局字体库（见 syncFontTextures 内部）。
            java.io.File uploadedFontsDir = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.getUploadedFontsDir(world);
            // 服务器资源库字体目录（server_lib/fonts）：限制模式下玩家不传字体，
            // 引用库字体的领域用库字体生成贴图（syncFontTextures 内部优先使用此来源）。
            java.io.File serverLibFontsDir = com.example.darksoulsstylepatch.domain.server.DomainServerLibrary.typeDir(
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT);
            // 同名共存：整理"某上传者名下的字体文件"为 (字体名|上传者) → 文件，供按引用精确定位取字
            java.util.Map<String, java.io.File> uploadedFontFiles = new java.util.HashMap<>();
            java.io.File[] fontFiles = uploadedFontsDir.listFiles();
            if (fontFiles != null) {
                for (java.io.File f : fontFiles) {
                    if (!f.isFile()) continue;
                    String logical = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.logicalNameOf(f.getName());
                    String hash = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.hashOfStoredName(f.getName());
                    java.util.UUID owner = com.example.darksoulsstylepatch.domain.server.DomainUploadRegistry.ownerOfFile(
                            world, DomainPayloads.ResourceType.FONT, logical, hash);
                    if (owner != null) uploadedFontFiles.put(logical + "|" + owner, f);
                }
            }
            // 只补画（cleanup=false）：清理必须拿"所有维度"的引用集合单独做一次，
            // 否则轮到没有领域的维度时会把共享目录里的贴图全删掉。
            com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.syncFontTextures(
                    fontTexDir, uploadedFontsDir, serverLibFontsDir, all,
                    com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.collectFontTextureNames(all),
                    uploadedFontFiles, false);
        } catch (Exception e) {
            System.err.println("[BBD] 领域字体贴图同步失败：" + e.getMessage());
        }
    }

    /**
     * 清理服务端存档中玩家上传的字体文件（纯缓存）：
     * 超过 uploadedFontTtlDays（默认 3 天）直接删除，**不看领域是否引用**；
     * 删除后给在线上传者发通知清掉"已上传指纹"（需要时再次保存领域会重新上传）。
     */
    private static void cleanupUploadedFonts(ServerWorld world, List<Domain> all) {
        try {
            long ttlDays = com.example.darksoulsstylepatch.config.ModConfig.uploadedFontTtlDays;
            if (ttlDays < 1) ttlDays = 3;
            if (ttlDays > 60) ttlDays = 60;
            long cutoff = System.currentTimeMillis() - ttlDays * 24L * 60L * 60L * 1000L;
            java.io.File dir = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.getUploadedFontsDir(world);
            if (!dir.exists()) return;
            java.io.File[] files = dir.listFiles();
            if (files == null) return;
            int deleted = 0;
            for (java.io.File f : files) {
                if (!f.isFile()) continue;
                if (f.lastModified() > cutoff) continue;
                String logical = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.logicalNameOf(f.getName());
                String hash = com.example.darksoulsstylepatch.domain.server.DomainResourceStore.hashOfStoredName(f.getName());
                java.util.UUID owner = com.example.darksoulsstylepatch.domain.server.DomainUploadRegistry.ownerOfFile(
                        world, DomainPayloads.ResourceType.FONT, logical, hash);
                try {
                    if (java.nio.file.Files.deleteIfExists(f.toPath())) {
                        deleted++;
                        com.example.darksoulsstylepatch.domain.server.DomainUploadRegistry.forget(
                                world, DomainPayloads.ResourceType.FONT, logical, hash);
                        notifyUploadFingerprintCleared(world, DomainPayloads.ResourceType.FONT, logical, owner);
                    }
                } catch (Exception ignored) {
                }
            }
            if (deleted > 0) {
                System.out.println("[BBD] 清理上传字体（TTL " + ttlDays + " 天，不检查引用）：删除=" + deleted + " 个");
            }
        } catch (Exception e) {
            System.err.println("[BBD] 清理上传字体失败：" + e.getMessage());
        }
    }

    /** 通知在线上传者清掉某个资源的上传指纹（服务端删除上传文件后调用；离线玩家下次登录指纹本就为空）。 */
    private static void notifyUploadFingerprintCleared(ServerWorld world, DomainPayloads.ResourceType type,
                                                       String name, java.util.UUID owner) {
        try {
            if (world == null || world.getServer() == null || owner == null || type == null || name == null) return;
            net.minecraft.server.network.ServerPlayerEntity target = world.getServer().getPlayerManager().getPlayer(owner);
            if (target == null) return;
            ServerPlayNetworking.send(target, new DomainPayloads.ResourceUploadAckPayload(type, name, false, "evicted"));
        } catch (Exception ignored) {
        }
    }

    /**
     * 清理服务器存档中不再被任何领域引用的资源文件（背景/音效）。
     *
     * **调用方应传"所有维度"的领域**，因为 backgrounds/ 和 sounds/ 目录也是所有维度共用的；
     * 只传当前维度会误删别的维度的文件。
     */
    private static void cleanupServerResourcesGlobal(ServerWorld world, List<Domain> all) {
        try {
            java.util.Set<String> backgrounds = new java.util.HashSet<>();
            java.util.Set<String> sounds = new java.util.HashSet<>();
            for (Domain d : all) {
                if (d == null) continue;
                if (d.backgroundConfig != null && d.backgroundConfig.selectedImage != null
                        && !"空".equals(d.backgroundConfig.selectedImage)) {
                    backgrounds.add(d.backgroundConfig.selectedImage);
                }
                if (d.soundConfig != null && d.soundConfig.selectedSound != null
                        && !"无".equals(d.soundConfig.selectedSound)
                        && !d.soundConfig.selectedSound.isEmpty()) {
                    sounds.add(d.soundConfig.selectedSound);
                }
            }
            com.example.darksoulsstylepatch.domain.server.DomainResourceStore.cleanup(world, DomainPayloads.ResourceType.BACKGROUND, backgrounds);
            com.example.darksoulsstylepatch.domain.server.DomainResourceStore.cleanup(world, DomainPayloads.ResourceType.SOUND, sounds);
            // 顺手清理 fonts/ 里历史上可能残留的 "*__*.png"（旧版上传格式；正常不存在）
            com.example.darksoulsstylepatch.domain.server.DomainResourceStore.cleanupStrayFontTextures(world);
        } catch (Exception e) {
            System.err.println("[BBD] 清理服务器领域资源失败：" + e.getMessage());
        }
    }


    /** 服务端：UUID → 玩家名（在线优先，其次 profileResolver，最后退回 UUID 串）。 */
    private static String serverPlayerName(ServerWorld world, UUID uuid) {
        if (world == null || world.getServer() == null) return uuid == null ? "" : uuid.toString();
        MinecraftServer server = world.getServer();
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p.getUuid().equals(uuid)) return p.getGameProfile().name();
        }
        try {
            Optional<GameProfile> profile = server.getApiServices().profileResolver().getProfileById(uuid);
            if (profile.isPresent()) return profile.get().name();
        } catch (Exception ignored) {
        }
        return uuid.toString();
    }
}
