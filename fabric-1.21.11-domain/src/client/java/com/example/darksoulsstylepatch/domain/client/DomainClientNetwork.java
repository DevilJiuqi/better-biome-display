package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.network.DomainNetwork;
import com.example.darksoulsstylepatch.domain.network.DomainPayloads;
import com.example.darksoulsstylepatch.domain.network.ManifestJson;
import com.example.darksoulsstylepatch.domain.server.DomainManifestTable;
import com.example.darksoulsstylepatch.util.BbdLog;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 领域系统「客户端网络」：接收器注册 + 全部 ClientPlayNetworking 发送。
 *
 * 由 DomainNetwork 拆分而来（2026-12-06 纯服务端适配）。
 * 内容从 DomainNetwork 原样搬迁，仅改类名与 package，逻辑未改动。
 * 服务端侧（payload 注册、服务端接收器、推送、贴图维护）仍留在 DomainNetwork。
 */
public final class DomainClientNetwork {

    private DomainClientNetwork() {
    }

    /** 申请编辑锁成功后的回调（收到 EditLockAck 时执行），客户端状态。 */
    private static Runnable pendingEditLockSuccess = null;

    /** 申请编辑锁被拒时的回调（参数为持锁玩家名），客户端状态。 */
    private static java.util.function.Consumer<String> pendingEditLockDenied = null;

    /** 注册客户端接收处理器（在客户端入口调用）。 */
    public static void registerClientReceivers() {
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.SyncPayload.ID,
                (payload, context) -> {
                    context.client().execute(() -> {
                        try {
                            List<Domain> domains = DomainNetwork.domainsFromJson(payload.json());
                            if (com.example.darksoulsstylepatch.util.BbdLog.isDiagEnabled()) {
                                StringBuilder ids = new StringBuilder();
                                for (Domain d : domains) {
                                    if (ids.length() > 0) ids.append(", ");
                                    ids.append(d.name).append("#")
                                            .append(d.id == null ? "?" : d.id.toString().substring(0, 8))
                                            .append("@").append(d.updatedAt);
                                }
                                com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 收到全量同步: 条数="
                                        + domains.size() + " 字节=" + payload.json().length() + " [" + ids + "]");
                            }
                            // 更新客户端领域缓存
                            DomainManager.clear();
                            for (Domain d : domains) {
                                DomainManager.put(d);
                            }
                            // 镜像一份到本地清单（磁盘），用于后续"按需拉取"改造
                            try {
                                com.example.darksoulsstylepatch.domain.client.LocalDomainStore.mirrorFrom(domains);
                            } catch (Exception e) {
                                System.err.println("[BBD] 本地清单镜像失败：" + e.getMessage());
                            }
                            // 领域清单（全量）到达 → 补做"进服时因数据未同步而挂起的
                            // 未引用字体贴图清理"（本次进服只做一次 ✔，不再靠"进了领域才清"✗）
                            try {
                                com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                                        .onDomainListArrived(domains);
                            } catch (Exception ignored) {
                            }
                        } catch (Exception e) {
                            System.err.println("[BBD] SyncPayload JSON 解析失败：" + e.getMessage());
                            e.printStackTrace();
                        }
                    });
                });

        // /domain settings 指令 → 服务端让客户端打开"该领域的参数设置界面"
        // （按 id 找，不看名字 → 领域再多、再重名也不会开错 ✔）
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.OpenDomainSettingsPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    try {
                        if (payload == null || payload.domainId() == null) return;
                        com.example.darksoulsstylepatch.domain.Domain target = null;
                        for (com.example.darksoulsstylepatch.domain.Domain d :
                                com.example.darksoulsstylepatch.domain.client.DomainManager.getAll()) {
                            if (d != null && payload.domainId().equals(d.id)) {
                                target = d;
                                break;
                            }
                        }
                        if (target == null) return;
                        net.minecraft.client.MinecraftClient.getInstance()
                                .setScreen(new com.example.darksoulsstylepatch.client.BiomeSettingsScreen(target, true));
                    } catch (Exception e) {
                        System.err.println("[BBD] 打开领域设置界面失败：" + e.getMessage());
                    }
                }));

        // ===== 清单按需同步（第五步：客户端接收） =====

        // 领域数据（区域响应 / 变更推送 / 移动加载共用）
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.DomainDataPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    try {
                        ManifestJson.Decoded decoded = ManifestJson.decodeDomainData(payload.json());
                        DomainManager.applySync(decoded.items, decoded.deletedIds, decoded.removedIds);
                        com.example.darksoulsstylepatch.domain.client.LocalDomainStore
                                .applySync(decoded.items, decoded.deletedIds);
                        BbdLog.diag("[BBD-DIAG] 收到领域数据: 条数=" + decoded.items.size()
                                + " 删除=" + decoded.deletedIds.size()
                                + " 移出=" + decoded.removedIds.size()
                                + " 内存共=" + DomainManager.getAll().size());
                        onFirstManifestArrivedOnce();
                    } catch (Exception e) {
                        System.err.println("[BBD] 处理领域数据失败：" + e.getMessage());
                    }
                }));

        // 详情响应：补全参数（版本相同时允许"补参数"覆盖）
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.DetailResponsePayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    try {
                        if (!payload.found()) {
                            DomainManager.applySync(List.of(), List.of(payload.domainId()));
                            com.example.darksoulsstylepatch.domain.client.LocalDomainStore
                                    .applySync(List.of(), List.of(payload.domainId()));
                            BbdLog.diag("[BBD-DIAG] 详情响应: 领域已不存在 " + DomainNetwork.shortId(payload.domainId()));
                            return;
                        }
                        Domain d = Domain.fromNetworkJson(payload.json());
                        if (d == null || d.id == null) return;
                        ManifestJson.Item it = new ManifestJson.Item(d, true);
                        DomainManager.applySync(List.of(it), List.of());
                        com.example.darksoulsstylepatch.domain.client.LocalDomainStore
                                .applySync(List.of(it), List.of());
                        BbdLog.diag("[BBD-DIAG] 详情已合并: name=" + d.name);
                    } catch (Exception e) {
                        System.err.println("[BBD] 处理详情响应失败：" + e.getMessage());
                    }
                }));

        // 我的列表：合并进内存（下次打开设置界面即可看到全部）
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.MyListPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    try {
                        List<Domain> list = ManifestJson.decodeMyList(payload.json());
                        List<ManifestJson.Item> items = new ArrayList<>();
                        for (Domain d : list) {
                            if (d != null) items.add(new ManifestJson.Item(d, true));
                        }
                        // 设置界面专用列表：整体替换（不受"走远移出"影响，跨远近都在）
                        DomainManager.setManagedList(list);
                        // 同时合并进渲染池并写磁盘清单（附近的能立刻显示，清单用于上报）
                        DomainManager.applySync(items, List.of());
                        com.example.darksoulsstylepatch.domain.client.LocalDomainStore
                                .applySync(items, List.of());
                        BbdLog.diag("[BBD-DIAG] 收到我的列表: 条数=" + list.size()
                                + " 内存共=" + DomainManager.getAll().size());
                        // 界面正开着 → 用新列表重建
                        com.example.darksoulsstylepatch.client.BiomeSettingsScreen.refreshFromMyList();
                    } catch (Exception e) {
                        System.err.println("[BBD] 处理我的列表失败：" + e.getMessage());
                    }
                }));

        // 编辑锁状态（定向下发）：只会有"我有权限的领域"，无权限领域永远收不到
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.EditLockStatePayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    try {
                        com.example.darksoulsstylepatch.domain.client.DomainManager.applyLockState(
                                payload.domainId(), payload.locked(), payload.lockerUuid(), payload.lockerName());
                    } catch (Exception e) {
                        System.err.println("[BBD] 处理编辑锁状态失败：" + e.getMessage());
                    }
                }));

        // 编辑锁回执：ok=true 进入编辑；false 被他人锁定（lockerName 为持锁玩家名）
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.EditLockAckPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    Runnable okCb = pendingEditLockSuccess;
                    java.util.function.Consumer<String> deniedCb = pendingEditLockDenied;
                    pendingEditLockSuccess = null;
                    pendingEditLockDenied = null;
                    if (payload.ok()) {
                        if (okCb != null) okCb.run();
                    } else {
                        if (deniedCb != null) deniedCb.accept(payload.lockerName());
                    }
                }));

        // 资源库清单响应：解析元数据缓存到客户端（供领域设置界面下拉展示"资源库★"分组）
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.ResourceListPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    try {
                        com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                                .onLibraryListReceived(payload.type(), payload.json());
                    } catch (Exception e) {
                        System.err.println("[BBD] 解析资源库清单失败：" + e.getMessage());
                    }
                }));

        // 服务器限制模式状态：缓存到客户端（供领域设置界面给出"本地文件其他玩家可能看不到"提示）
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.RestrictStatusPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    try {
                        com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                                .setServerRestrictMode(payload.restrictMode());
                        // 服务器可能刚重扫过资源库（/domain restrict reload）：刷新当前领域引用的清单，
                        // 服主替换 server_lib 里的同名文件后，领域内的玩家无需重进即可拿到新内容
                        com.example.darksoulsstylepatch.domain.client.DomainResourceManager.refreshLibraryListsForDomain(
                                com.example.darksoulsstylepatch.domain.client.DomainHudManager.getCurrentDomain());
                    } catch (Exception e) {
                        System.err.println("[BBD] 处理限制模式状态失败：" + e.getMessage());
                    }
                }));

        // 上传回执：服务端确认收到 / 被拒（限制模式、超配额）
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.ResourceUploadAckPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    try {
                        DomainClientNetwork.handleUploadAck(payload.type(), payload.name(), payload.accepted(), payload.reason());
                    } catch (Exception e) {
                        System.err.println("[BBD] 处理上传回执失败：" + e.getMessage());
                    }
                }));

        // 资源响应：分块拼装后写入本地缓存
        ClientPlayNetworking.registerGlobalReceiver(DomainPayloads.ResourceResponsePayload.ID,
                (payload, context) -> {
                    context.client().execute(() -> {
                        try {
                            if (payload.found()) {
                                com.example.darksoulsstylepatch.domain.client.DomainResourceManager.saveClientCacheChunk(
                                        payload.type(), payload.name(), payload.chunkIndex(), payload.totalChunks(), payload.content(),
                                        payload.owner());
                                if (payload.chunkIndex() == payload.totalChunks() - 1) {
                                    com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 资源下载完成：type=" + payload.type() + " name=" + payload.name());
                                    // 下载完成 → 清掉该资源的"加载失败"标记：
                                    // 渲染线程可能在文件到位之前就先尝试过一次（那次会记下失败标记），
                                    // 不清掉的话即使下载完成也永远不会显示（表现：领域名/图片一直是默认或空）。
                                    com.example.darksoulsstylepatch.domain.client.DomainHudManager.clearFailedMarker(
                                            payload.type().name(), payload.name());
                                    if (payload.type() == DomainPayloads.ResourceType.FONT_TEXTURE) {
                                        com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                                                .clearFontTextureRetry(payload.name());
                                    }
                                }
                            } else {
                                System.err.println("[BBD] 服务器无此领域资源：" + payload.type() + "/" + payload.name());
                                // A：服务端明确没有这个文件 → 清掉客户端的"已上传指纹"，
                                // 否则服务端被定时清理删掉后，客户端一直以为"传过了"，永远补不回来。
                                if (payload.type() != DomainPayloads.ResourceType.FONT_TEXTURE) {
                                    clearFingerprintOf(payload.type(), payload.name());
                                }
                                if (payload.type() == DomainPayloads.ResourceType.FONT_TEXTURE) {
                                    // 字体贴图很可能**还在服务端排队生成**（每 tick 一张、有间隔）→
                                    // 不当永久失败：允许隔 1 秒重试若干次（生成好之后就能拿到）。
                                    com.example.darksoulsstylepatch.domain.client.DomainHudManager.clearFailedMarker(
                                            payload.type().name(), payload.name());
                                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                                            .allowFontTextureRetry(payload.name());
                                } else {
                                    // 其它资源：服务器明确没有 → 不再阻塞显示（回退显示，避免永久卡死）
                                    com.example.darksoulsstylepatch.domain.client.DomainHudManager.markResourceDownloadFailed(
                                            payload.type().name() + "/" + payload.name());
                                }
                            }
                        } catch (Exception e) {
                            System.err.println("[BBD] 客户端缓存领域资源失败：" + e.getMessage());
                        }
                    });
                });
    }

    // ========== 客户端发送 ==========

    // ==================== 清单按需同步（第五步：客户端发送） ====================

    /** 进服上报：把本地清单的 [id, updatedAt] 报给服务端（服务端只记不发）。 */
    public static void sendManifestReport() {
        try {
            java.util.Map<UUID, Long> versions =
                    com.example.darksoulsstylepatch.domain.client.LocalDomainStore.exportVersions();
            ClientPlayNetworking.send(new DomainPayloads.ManifestReportPayload(
                    ManifestJson.encodeReport(versions)));
            com.example.darksoulsstylepatch.util.BbdLog.diag(
                    "[BBD-DIAG] 发送清单上报: " + versions.size() + " 条");
        } catch (Exception e) {
            System.err.println("[BBD] 发送清单上报失败：" + e.getMessage());
        }
    }

    /** 区域请求：进服 / 切维度时发一次，之后交给服务端的移动检测。 */
    public static void sendAreaRequest() {
        try {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc == null || mc.player == null || mc.world == null) return;
            String dim = mc.world.getRegistryKey().getValue().toString();
            ClientPlayNetworking.send(new DomainPayloads.AreaRequestPayload(
                    mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ(),
                    dim, DomainManifestTable.AREA_RADIUS));
            com.example.darksoulsstylepatch.util.BbdLog.diag(
                    "[BBD-DIAG] 发送区域请求: 维度=" + dim
                            + " 坐标=" + mc.player.getBlockX() + "," + mc.player.getBlockZ()
                            + " 半径=" + DomainManifestTable.AREA_RADIUS);
        } catch (Exception e) {
            System.err.println("[BBD] 发送区域请求失败：" + e.getMessage());
        }
    }

    /** 详情请求节流：同一领域 2 秒内只请求一次。 */
    private static final java.util.Map<UUID, Long> detailRequestAt = new java.util.HashMap<>();

    /** 请求某个领域的完整参数（进入领域且本地没有参数时调用）。 */
    public static void requestDomainDetail(UUID domainId) {
        if (domainId == null) return;
        long now = System.currentTimeMillis();
        Long last = detailRequestAt.get(domainId);
        if (last != null && now - last < 2000L) return;
        detailRequestAt.put(domainId, now);
        try {
            ClientPlayNetworking.send(new DomainPayloads.DetailRequestPayload(domainId));
            com.example.darksoulsstylepatch.util.BbdLog.diag(
                    "[BBD-DIAG] 请求领域详情: " + DomainNetwork.shortId(domainId));
        } catch (Exception ignored) {
        }
    }

    /** 请求"我创建的 + 授权给我的"完整列表（打开设置界面时）。 */
    public static void requestMyList() {
        try {
            ClientPlayNetworking.send(new DomainPayloads.MyListRequestPayload());
            com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 请求我的列表");
        } catch (Exception ignored) {
        }
    }

    /** 进服首次收到清单的标志（用于触发一次"未引用贴图清理"）。 */
    private static boolean firstManifestArrived = false;

    /** 退世界时重置（下次进服重新触发一次清理）。 */
    public static void resetManifestSession() {
        firstManifestArrived = false;
        detailRequestAt.clear();
    }

    private static void onFirstManifestArrivedOnce() {
        if (firstManifestArrived) return;
        firstManifestArrived = true;
        try {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            // 单机：贴图随存档自带（服务端同进程可读），不做"未引用清理"，否则会把本机贴图删光
            if (mc != null && mc.isInSingleplayer()) return;
            // 关键：用**磁盘清单**做清理依据，而不是"内存里附近的那几个领域"
            // （按需加载下内存只有附近领域，用它清理会误删远处领域引用的贴图）
            java.util.List<Domain> all =
                    com.example.darksoulsstylepatch.domain.client.LocalDomainStore.getAll();
            com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                    .onDomainListArrived(all);
            BbdLog.diag("[BBD-DIAG] 首次清单到达：按磁盘清单清理未引用贴图，清单条数=" + all.size());
        } catch (Exception ignored) {
        }
    }

    /** 客户端请求创建/更新领域（改全部内容，兼容旧调用）。 */
    public static void sendCreateUpdate(Domain domain) {
        sendCreateUpdate(domain, DomainPayloads.CHANGE_ALL);
    }

    /**
     * 客户端请求创建/更新领域。
     *
     * @param changeMask 本次改了哪些部分（形状 / 名字 / HUD 参数）。
     *                   服务端只合并这些字段，其余保持服务端当前值 ——
     *                   这样"A 保存形状"不会把"B 刚加的权限/刚改的参数"一起覆盖掉。
     */
    public static void sendCreateUpdate(Domain domain, int changeMask) {
        if (domain == null) return;
        // 保存前补上"引用的字体/背景/音效内容哈希"：
        // 进领域时客户端/服务端据此校验本地缓存内容，内容不符 → 重新下载。
        com.example.darksoulsstylepatch.domain.client.DomainResourceManager.fillReferenceHashes(domain);
        // 先上传领域引用的自定义资源，再提交领域数据
        uploadDomainResources(domain);
        ClientPlayNetworking.send(new DomainPayloads.CreateUpdatePayload(domain.toNetworkJson(), changeMask));
        com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 提交领域变更: name="
                + domain.name + " id=" + domain.id
                + " mask=" + changeMask
                + "（形状=" + ((changeMask & DomainPayloads.CHANGE_SHAPE) != 0)
                + " 名字=" + ((changeMask & DomainPayloads.CHANGE_NAME) != 0)
                + " 参数=" + ((changeMask & DomainPayloads.CHANGE_PARAMS) != 0) + "）");
    }

    /** 多人：把领域引用的、本地有的资源文件分块上传给服务器（服务器按哈希去重存储）。 */
    private static void uploadDomainResources(Domain domain) {
        if (domain == null) return;
        // 限制模式：服务端会拒绝全部上传 → 客户端干脆不发，省掉白跑的那几百个分块。
        // 即使这个判断错了（看错状态），回执机制也不会让文件被误记成"已上传"，状态变化后仍会自动重传。
        if (com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isServerRestrictMode()) {
            return;
        }
        try {
            // 字体：玩家端【不】在本地光栅化生成贴图（STB 光栅化在玩家端会越界写 native 堆导致崩溃），
            // 只把字体文件上传给服务端；服务端线程生成"领域名+字体"PNG 存存档 fonts/（幂等，按哈希去重）。
            // 单机/局域网房主：无需上传（isLocalHost），贴图由集成服务端从客户端字体库直接生成。
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            boolean isLocalHost = mc != null && mc.isInSingleplayer();
            // 来源为资源库的引用无需上传（服务端 server_lib 已有该文件）；只上传玩家本地文件，
            // 避免同名时把资源库文件当成"玩家本地文件"重复上传。
            // 上传者身份（同名共存的关键）：把自己 UUID 记进引用，表示"这条引用指向我上传的那一份"
            String me = mc != null && mc.player != null ? mc.player.getUuid().toString() : "";
            if (!isLocalHost && domain.textConfig != null && domain.textConfig.selectedFont != null
                    && !"默认".equals(domain.textConfig.selectedFont)
                    && !domain.textConfig.selectedFont.isEmpty()
                    && !com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                            domain.textConfig.selectedFontFromLibrary, DomainPayloads.ResourceType.FONT,
                            domain.textConfig.selectedFont)) {
                // 只上传"玩家自己 fonts 文件夹里的那一份"（别人的缓存文件不算自己的：不上传、不改归属）
                File fontFile = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findLocalOwnFile(
                        DomainPayloads.ResourceType.FONT, domain.textConfig.selectedFont);
                if (fontFile != null) {
                    if (!me.isEmpty()) domain.textConfig.fontUploader = me;
                    sendUploadChunks(DomainPayloads.ResourceType.FONT, domain.textConfig.selectedFont, fontFile);
                }
            }
            // 背景
            if (domain.backgroundConfig != null && domain.backgroundConfig.selectedImage != null
                    && !"空".equals(domain.backgroundConfig.selectedImage)
                    && !com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                            domain.backgroundConfig.selectedImageFromLibrary, DomainPayloads.ResourceType.BACKGROUND,
                            domain.backgroundConfig.selectedImage)) {
                File f = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findLocalOwnFile(
                        DomainPayloads.ResourceType.BACKGROUND, domain.backgroundConfig.selectedImage);
                if (f != null) {
                    if (!me.isEmpty()) domain.backgroundConfig.imageUploader = me;
                    sendUploadChunks(DomainPayloads.ResourceType.BACKGROUND, domain.backgroundConfig.selectedImage, f);
                }
            }
            // 音效
            if (domain.soundConfig != null && domain.soundConfig.selectedSound != null
                    && !"无".equals(domain.soundConfig.selectedSound)
                    && !domain.soundConfig.selectedSound.isEmpty()
                    && !com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                            domain.soundConfig.selectedSoundFromLibrary, DomainPayloads.ResourceType.SOUND,
                            domain.soundConfig.selectedSound)) {
                File f = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findLocalOwnFile(
                        DomainPayloads.ResourceType.SOUND, domain.soundConfig.selectedSound);
                if (f != null) {
                    if (!me.isEmpty()) domain.soundConfig.soundUploader = me;
                    sendUploadChunks(DomainPayloads.ResourceType.SOUND, domain.soundConfig.selectedSound, f);
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 上传领域资源失败：" + e.getMessage());
        }
    }

    /**
     * 本会话"服务端已确认收到"的资源指纹：key = type.name() + "/" + name → 指纹值（文件长度+修改时间）。
     * 只在收到 accepted=true 的回执后才写入——客户端不需要自己猜限制模式状态。
     */
    private static final java.util.Map<String, Long> UPLOADED_FINGERPRINT = new java.util.HashMap<>();

    /** 已发出、等待服务端回执的指纹（避免同一文件重复并发上传）。 */
    private static final java.util.Map<String, Long> PENDING_UPLOAD_FINGERPRINT = new java.util.HashMap<>();

    /**
     * 清空上传指纹缓存，强制下次保存领域时重新上传。
     * 必须在上传通道状态变化后调用：
     * - 限制模式下上传会被服务端**拒绝**，关掉后需要重传；
     * - 切换到另一台服务器时同样需要重传（指纹是"会话级"的，不分服务器）。
     */
    public static void clearUploadFingerprints() {
        UPLOADED_FINGERPRINT.clear();
        PENDING_UPLOAD_FINGERPRINT.clear();
    }

    /** 背景图不符合规格（超 10MB 或尺寸超 4096×4096）时的提示（聊天框，仅该玩家可见）。 */
    private static void warnImageInvalid(File file) {
        try {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc != null && mc.player != null) {
                mc.player.sendMessage(net.minecraft.text.Text.literal(
                        "[领域资源] 无法上传背景图：" + file.getName()
                                + " 超过 10MB 或尺寸大于 4096×4096，服务器不会保存（其他玩家会看不到）"), false);
            }
        } catch (Exception ignored) {
        }
    }

    /** 单文件超过上限时的提示（聊天框，仅该玩家可见）。 */
    private static void warnFileTooLarge(File file) {
        try {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc != null && mc.player != null) {
                long maxMb = (long) DomainPayloads.MAX_UPLOAD_BYTES / 1024L / 1024L;
                long fileMb = file.length() / 1024L / 1024L;
                mc.player.sendMessage(net.minecraft.text.Text.translatable(
                        "better-biome-display.domain.upload_too_large",
                        String.valueOf(maxMb), String.valueOf(fileMb)), false);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 处理服务端上传回执：
     * - accepted=true → 把"待回执"指纹转为"已上传"（之后同内容不再重传）；
     * - accepted=false → 不记账（以后会自动重传）；超配额时顺便给上传者一条聊天提示。
     */
    public static void handleUploadAck(DomainPayloads.ResourceType type, String name, boolean accepted, String reason) {
        if (type == null || name == null || name.isEmpty()) return;
        String key = type.name() + "/" + name;
        Long fp = PENDING_UPLOAD_FINGERPRINT.remove(key);
        if (accepted) {
            if (fp != null) UPLOADED_FINGERPRINT.put(key, fp);
            return;
        }
        if ("evicted".equals(reason)) {
            // 服务端已删除这个旧上传文件（配额淘汰/字体 TTL 清理）→ 清掉"已上传"指纹，
            // 下次保存领域引用它时会重新上传；静默处理，不弹提示
            UPLOADED_FINGERPRINT.remove(key);
            return;
        }
        if ("quota".equals(reason)) {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc != null && mc.player != null) {
                mc.player.sendMessage(net.minecraft.text.Text.translatable(
                        "better-biome-display.domain.upload_rejected_quota"), false);
            }
        } else if ("invalid".equals(reason)) {
            // 规格不符（图片超 10MB 或尺寸超 4096×4096）：服务器不会存，别人也看不到
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc != null && mc.player != null) {
                mc.player.sendMessage(net.minecraft.text.Text.literal(
                        "[领域资源] 服务器拒绝了这个背景图：超过 10MB 或尺寸大于 4096×4096，无法识别（其他玩家会看不到）"), false);
            }
        }
    }

    /**
     * 按 64KB 分块发送一个资源文件给服务器。
     * 【指纹跳过】本会话内已上传过且本地文件未变化 → 不再重复上传（服务端按内容哈希去重，幂等）。
     * 仅"新增/换文件/文件内容变化"（含创建新领域引用新文件）才真正上传；
     * 只调整动画参数不改资源时不触发重传。
     */
    private static void sendUploadChunks(DomainPayloads.ResourceType type, String name, File file) {
        try {
            if (file == null || !file.exists()) return;
            // 单文件硬上限（20MB，超出服务端也无法识别）→ 干脆不发，省掉白传的流量，并直接告诉玩家原因
            if (file.length() > DomainPayloads.MAX_UPLOAD_BYTES) {
                warnFileTooLarge(file);
                return;
            }
            // 图片额外校验：≤10MB 且像素数 ≤4096×4096（否则传上去别人也永远看不到，纯白传流量）
            if (type == DomainPayloads.ResourceType.BACKGROUND
                    && !com.example.darksoulsstylepatch.config.ResourceValidator.isImageUsable(file)) {
                warnImageInvalid(file);
                return;
            }
            long fingerprint = file.length() * 1000003L + file.lastModified();
            String key = type.name() + "/" + name;
            // 只有"服务端已确认收到"（回执 accepted=true）才记入 UPLOADED_FINGERPRINT
            Long prev = UPLOADED_FINGERPRINT.get(key);
            if (prev != null && prev.longValue() == fingerprint) return; // 已确认上传成功且未变化
            Long pending = PENDING_UPLOAD_FINGERPRINT.get(key);
            if (pending != null && pending.longValue() == fingerprint) return; // 已发出，等待回执

            byte[] full = java.nio.file.Files.readAllBytes(file.toPath());
            int totalChunks = (full.length + DomainNetwork.CHUNK_SIZE - 1) / DomainNetwork.CHUNK_SIZE;
            if (totalChunks == 0) return;
            for (int i = 0; i < totalChunks; i++) {
                int start = i * DomainNetwork.CHUNK_SIZE;
                int len = Math.min(DomainNetwork.CHUNK_SIZE, full.length - start);
                byte[] chunk = java.util.Arrays.copyOfRange(full, start, start + len);
                ClientPlayNetworking.send(new DomainPayloads.ResourceUploadPayload(type, name, i, totalChunks, chunk));
            }
            PENDING_UPLOAD_FINGERPRINT.put(key, fingerprint);
        } catch (Exception e) {
            System.err.println("[BBD] 分块上传领域资源失败：" + name + " -> " + e.getMessage());
        }
    }

    /** 客户端请求删除领域（单机与多人统一走网络路径，服务端校验权限后广播）。 */
    public static void sendDelete(java.util.UUID id) {
        if (id == null) return;
        // 删除前清掉该领域引用资源的"已上传指纹"：
        // 否则删掉后再建一个引用同一文件的领域，指纹没变 → 客户端认为"已传过"→ 跳过上传 → 服务端没有该文件。
        try {
            Domain d = com.example.darksoulsstylepatch.domain.client.DomainManager.findById(id);
            if (d != null) clearResourceFingerprints(d);
        } catch (Exception ignored) {
        }
        ClientPlayNetworking.send(new DomainPayloads.DeletePayload(id));
    }

    /** 清掉某个领域引用的字体/背景/音效的上传指纹（下次保存会重新上传）。 */
    private static void clearResourceFingerprints(Domain d) {
        if (d == null) return;
        if (d.textConfig != null) {
            clearFingerprintOf(DomainPayloads.ResourceType.FONT, d.textConfig.selectedFont);
        }
        if (d.backgroundConfig != null) {
            clearFingerprintOf(DomainPayloads.ResourceType.BACKGROUND, d.backgroundConfig.selectedImage);
        }
        if (d.soundConfig != null) {
            clearFingerprintOf(DomainPayloads.ResourceType.SOUND, d.soundConfig.selectedSound);
        }
    }

    /** 清掉某个资源的指纹（key 形如 "FONT/名字"）。 */
    private static void clearFingerprintOf(DomainPayloads.ResourceType type, String name) {
        if (type == null || name == null || name.isEmpty()) return;
        String prefix = type.name() + "/" + name;
        UPLOADED_FINGERPRINT.keySet().removeIf(k -> k.equals(prefix) || k.startsWith(prefix));
        PENDING_UPLOAD_FINGERPRINT.keySet().removeIf(k -> k.equals(prefix) || k.startsWith(prefix));
    }

    /** 客户端请求服务器下发某个资源文件（进领域时缺失才调用）。 */
    public static void sendResourceRequest(DomainPayloads.ResourceType type, String name) {
        sendResourceRequest(type, name, "", false);
    }

    /**
     * 客户端请求服务器下发某个资源文件（带来源与期望内容哈希）。
     * @param fromLibrary true=资源库来源（只取 server_lib 当前文件，服主替换后立即生效）；
     *                    false=本地来源（取玩家上传存储，并按 expectedHash 校验，不符拒发）
     */
    public static void sendResourceRequest(DomainPayloads.ResourceType type, String name,
                                           String expectedHash, boolean fromLibrary) {
        sendResourceRequest(type, name, expectedHash, fromLibrary, "");
    }

    /**
     * 同上，并带"上传者"（同名共存：服务端按 (名字+上传者) 精确定位该引用那一份文件）。
     * @param owner 引用的上传者 UUID（空=旧数据，按名字取最新）
     */
    public static void sendResourceRequest(DomainPayloads.ResourceType type, String name,
                                           String expectedHash, boolean fromLibrary, String owner) {
        ClientPlayNetworking.send(new DomainPayloads.ResourceRequestPayload(
                type, name, expectedHash == null ? "" : expectedHash, fromLibrary, owner == null ? "" : owner));
    }

    /** 客户端请求服务器资源库（server_lib）清单（打开领域设置界面时调用，仅元数据）。 */
    public static void requestLibraryList(DomainPayloads.ResourceType type) {
        try {
            ClientPlayNetworking.send(new DomainPayloads.ResourceListRequestPayload(type));
        } catch (Exception e) {
            System.err.println("[BBD] 请求资源库清单失败：" + e.getMessage());
        }
    }

    /** 客户端请求全量同步（进世界时调用，重进世界领域不丢；单机与多人统一走网络路径）。 */
    public static void requestSync() {
        ClientPlayNetworking.send(new DomainPayloads.RequestSyncPayload());
    }

    /** 申请进入领域形状编辑（加锁）。onLocked 成功进入编辑；onDenied 传回持锁玩家名（可能为空）。 */
    public static void requestEditLock(UUID domainId, Runnable onLocked, java.util.function.Consumer<String> onDenied) {
        if (domainId == null) return;
        pendingEditLockSuccess = onLocked;
        pendingEditLockDenied = onDenied;
        ClientPlayNetworking.send(new DomainPayloads.EditLockPayload(domainId, true));
    }

    /** 释放领域形状编辑锁（保存完成/撤销修改/放弃时调用）。 */
    public static void sendEditLockRelease(UUID domainId) {
        if (domainId == null) return;
        ClientPlayNetworking.send(new DomainPayloads.EditLockPayload(domainId, false));
    }

    /**
     * 客户端：请服务端按**当前（可能还没保存的）参数**现画一张贴图（规格四：用字体就现画）。
     * 服务端画完写入存档 fonts/，客户端随后按需下载即可显示（**无需先保存领域**）。
     */
    public static void sendPreviewTextureRequest(Domain d) {
        try {
            if (d == null || d.textConfig == null || d.id == null) return;
            String font = d.textConfig.selectedFont;
            if (font == null || font.isEmpty() || "默认".equals(font)) return;
            String display = (d.name == null || d.name.isEmpty()) ? "(未命名)" : d.name;
            boolean fromLibrary = DomainResourceManager.resolveLibraryOrigin(
                    d.textConfig.selectedFontFromLibrary, DomainPayloads.ResourceType.FONT, font);
            DomainPayloads.PreviewTextureRequest req = new DomainPayloads.PreviewTextureRequest();
            req.domainId = d.id.toString();
            req.display = display;
            req.font = font;
            req.fromLibrary = fromLibrary;
            req.uploader = d.textConfig.fontUploader == null ? "" : d.textConfig.fontUploader;
            req.resolution = d.textConfig.getFontResolution();
            req.outline = d.textConfig.getOutlineWidth();
            ClientPlayNetworking.send(new DomainPayloads.PreviewTextureRequestPayload(
                    DomainNetwork.GSON.toJson(req)));
        } catch (Exception e) {
            // 未连接/单机发送失败属正常：本地有字体就直接逐字渲染，无需贴图
        }
    }
}
