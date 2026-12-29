package com.example.darksoulsstylepatch.domain;

import com.example.darksoulsstylepatch.domain.item.DomainItems;
import com.example.darksoulsstylepatch.domain.network.DomainNetwork;
import net.fabricmc.api.ModInitializer;

/**
 * 领域系统服务端/共同入口。
 * 负责注册领域系统所需的物品、网络等。
 */
public class DomainMod implements ModInitializer {

    public static final String MOD_ID = "better-biome-display-domain";

    /** 字体贴图低频维护计时（每 6000 tick = 5 分钟一轮：补画缺失 + 回收无引用贴图）。 */
    private static int fontTextureMaintenanceTicks = 0;

    /** tick 里出现的异常键（同一错误只记一次，避免每 tick 刷屏）。 */
    private static final java.util.Set<String> TICK_ERRORS_LOGGED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 记录一次 tick 异常；同一条只记一次，最多记 16 种。 */
    private static void logTickError(String where, Throwable t) {
        String key = where + "|" + t.getClass().getName() + "|" + t.getMessage();
        if (!TICK_ERRORS_LOGGED.add(key)) return;
        if (TICK_ERRORS_LOGGED.size() > 16) return;
        System.err.println("[BBD] 服务端 tick 异常（同一错误只记一次）：" + where + " → " + t);
    }

    @Override
    public void onInitialize() {
        DomainItems.register();
        DomainNetwork.registerPayloadTypes();
        DomainNetwork.registerServerReceivers();
        com.example.darksoulsstylepatch.domain.server.DomainCommands.register();

        // 确保 server_lib 资源库目录结构存在（config/better-biome-display/server_lib/{fonts,backgrounds,sounds}）
        com.example.darksoulsstylepatch.domain.server.DomainServerConfig.ensureDirs();

        // 专用服务器：开服就把 jar 内自带的 LWJGL 解压并初始化（世界加载前完成自检）。
        // 原版专用服务器不带 LWJGL，没有这一步就画不出领域名贴图；客户端/单机不执行（用 Minecraft 自带那份）。
        try {
            if (com.example.darksoulsstylepatch.domain.util.ServerLwjglBootstrap.isDedicatedServer()) {
                com.example.darksoulsstylepatch.domain.util.ServerLwjglBootstrap.initializeAtServerStart();
            }
        } catch (Throwable t) {
            System.err.println("[BBD] 服务端自带 LWJGL 初始化异常：" + t);
        }

        // 字体贴图生成队列：每 tick 最多生成 1 张（间隔 ≥0.5s），防止"一次保存涉及多个领域"时集中光栅化导致 native 崩溃
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            // 转让请求：清理超时 / 目标已离线的请求
            try {
                com.example.darksoulsstylepatch.domain.server.DomainTransferManager.tick(server);
            } catch (Exception ignored) {
            }
            // 清单移动检测：只对"走过 64 格 / 换维度"的玩家查一次附近
            try {
                com.example.darksoulsstylepatch.domain.network.DomainNetwork.tickManifestMovement(server);
            } catch (Exception ignored) {
            }
            // 贴图生成队列（纯 CPU，服务端版）：每 tick 最多生成 1 张，间隔 ≥0.5s
            try {
                com.example.darksoulsstylepatch.domain.util.ServerFontTextureService.tickPendingFontTextures();
            } catch (Throwable t) {
                // 用 Throwable 兜底（NoClassDefFoundError 等 Error 不会被 catch(Exception) 捕获），
                // 但绝不静默：同一条错误只记一次，否则会每 tick 刷屏且完全看不出问题。
                logTickError("贴图生成队列", t);
            }
            // 画好的预览贴图 → **按需发给发起请求的那个玩家**（不广播）
            try {
                com.example.darksoulsstylepatch.domain.network.DomainNetwork.tickFontTextureDelivery(server);
            } catch (Exception ignored) {
            }

            // 低频维护（每 5 分钟一轮）：补画缺失贴图 + 回收"无引用且超过 10 分钟"的贴图
            try {
                if (++fontTextureMaintenanceTicks >= 6000) {
                    fontTextureMaintenanceTicks = 0;
                    com.example.darksoulsstylepatch.domain.network.DomainNetwork.periodicFontTextureMaintenance(server);
                }
            } catch (Exception ignored) {
            }
        });

        // 玩家下线/退出服务器：清理其持有的领域编辑锁，避免永久卡锁
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            try {
                java.util.UUID uuid = handler.getPlayer().getUuid();
                if (uuid == null) return;
                // 释放锁 + 只把解锁状态推给有权限的玩家（不再全量广播）
                com.example.darksoulsstylepatch.domain.network.DomainNetwork.releaseLocksOnDisconnect(server, uuid);
                // 丢弃该玩家的清单表与位置记录
                com.example.darksoulsstylepatch.domain.server.DomainManifestTable.drop(uuid);
            } catch (Exception e) {
                System.err.println("[BBD] 下线清理编辑锁失败：" + e.getMessage());
            }
        });

        // 玩家首次进入世界：自动赠送一个领域魔杖 + 一本领域管理之书（每存档每人一次）
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            try {
                com.example.darksoulsstylepatch.domain.server.StarterGift.onPlayerJoin(server, handler.getPlayer());
            } catch (Exception e) {
                System.err.println("[BBD] 登录赠送物品异常：" + e.getMessage());
            }
        });
    }
}
