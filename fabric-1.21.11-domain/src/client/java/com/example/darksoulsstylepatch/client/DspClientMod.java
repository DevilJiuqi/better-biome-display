package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.EventHandler;
import com.example.darksoulsstylepatch.config.ModConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DspClientMod implements ClientModInitializer {
    private boolean wasInWorld = false;
    private static boolean dimensionsScanned = false;
    /** 上一次所在的维度（用于检测主世界↔下界↔末地切换）。 */
    private String lastDimensionKey = null;



    @Override
    public void onInitializeClient() {
        // ===== 先把 main 侧的回调钩子挂上（main 不再直接引用任何客户端类） =====
        ModConfig.onConfigChanged = HudRenderer::markConfigDirty;
        ModConfig.onCooldownReset = HudRenderer::resetAllCooldownState;
        ModConfig.onInvalidDimensionsClean = DspClientMod::cleanInvalidCustomDimensions;
        // 领域之书的界面打开逻辑（物品本体在 main，服务端下不注入 → 只返回 SUCCESS）
        com.example.darksoulsstylepatch.domain.client.DomainTomeClient.register();

        HudRenderer.register();
        com.example.darksoulsstylepatch.domain.client.DomainHudManager.register();
        com.example.darksoulsstylepatch.domain.client.DomainSelectionRenderer.register();
        com.example.darksoulsstylepatch.domain.client.DomainSelectionWorldRenderer.register();
        com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.registerClientReceivers();

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            ModConfig.init();

            ModConfig.shadowEnabled = true;
            ModConfig.shadowX = 1;
            ModConfig.shadowY = 1;
            ModConfig.displayDelay = 0;
            ModConfig.cooldown = 50;

            if ("default".equals(ModConfig.biomeDisplayConfig.selectedFont)) {
                ModConfig.biomeDisplayConfig.selectedFont = "默认";
                ModConfig.saveConfig();
            }

            // 启动时清理超过配置天数未访问的领域资源缓存（按服务器隔离的 cache/ 目录，TTL 清理）
            try {
                com.example.darksoulsstylepatch.domain.client.DomainResourceManager.cleanupExpiredCache();
            } catch (Exception e) {
                System.err.println("[BBD] 清理领域资源缓存失败：" + e.getMessage());
            }

            try {
                File fontFolder = new File(client.runDirectory, "config/better-biome-display/fonts/");
                ModConfig.scanFontFolder(fontFolder.getAbsolutePath());
            } catch (Exception e) {
                System.err.println("[BBD] 扫描字体文件夹失败：" + e.getMessage());
                e.printStackTrace();
                ModConfig.availableFonts.clear();
                ModConfig.availableFonts.add("默认");
            }
        });

        ModKeyBindings.register();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            boolean isInWorld = client.world != null && client.player != null;

            // 刚进入世界：请求领域全量同步（重进世界领域不丢）
            if (isInWorld && !wasInWorld) {
                try {
                    // 服务器切换检测：资源库清单/请求记录/下载缓冲/贴图纹理等内存态按服务器隔离
                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager.onServerChanged();
                    // 清单按需同步：先上报本地版本，再请求周围区域（两个独立包，不合并）
                    com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendManifestReport();
                    com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendAreaRequest();
                    // 预拉"我创建的 + 授权给我的"完整参数：打开设置界面时就不用手等参数了
                    com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.requestMyList();
                    // 记下当前维度，避免下面的"维度变化"分支重复 clear + 请求一次
                    lastDimensionKey = client.world.getRegistryKey().getValue().toString();

                    // 进世界预热已移除：
                    // 图片/贴图解码已挪到后台线程（AsyncTextureDecode），预热不再有意义；
                    // 音效解码也已挪到后台，且进世界那一下的 51ms 也被省掉。
                } catch (Exception e) {
                    System.err.println("[BBD] 请求领域同步失败：" + e.getMessage());
                }
            }

            // 维度变化（主世界 ↔ 下界 ↔ 末地）：清内存 + 重新请求本维度。
            // 服务端只下发"玩家所在维度"的领域，不重新请求会一直显示上一个维度的数据。
            // 不做"首次跳过"判断：传送瞬间 client.world 可能短暂为 null 导致误判，
            // 而首次进世界时内存本来就是空的，clear 无副作用。
            if (isInWorld) {
                String dimKey = client.world.getRegistryKey().getValue().toString();
                if (!dimKey.equals(lastDimensionKey)) {
                    lastDimensionKey = dimKey;
                    try {
                        // 换维度：清掉上一维度的内存数据（磁盘保留），再请求本维度
                        com.example.darksoulsstylepatch.domain.client.DomainManager.clear();
                        com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendAreaRequest();
                        // 同时预拉"我的列表"：本维度里自己创建/被授权的领域完整参数
                        com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.requestMyList();
                    } catch (Exception e) {
                        System.err.println("[BBD] 切维度请求区域失败：" + e.getMessage());
                    }
                }
            } else {
                lastDimensionKey = null;
            }

            // 进入世界时扫描维度（只执行一次）
            if (isInWorld && !dimensionsScanned) {
                scanAndCacheDimensions(client);
                dimensionsScanned = true;
            }
            
            // 退出世界时重置扫描标志
            if (!isInWorld) {
                dimensionsScanned = false;
            }
            
            if (wasInWorld && !isInWorld) {
                HudRenderer.resetAllState();
                EventHandler.resetDebounceState();
                com.example.darksoulsstylepatch.domain.client.DomainInputHandler.getSelection().reset();
                com.example.darksoulsstylepatch.domain.client.DomainManager.clear();
                // 退出世界：把防抖中的清单立刻写盘，避免丢失最后 1 秒的改动
                try {
                    com.example.darksoulsstylepatch.domain.client.LocalDomainStore.flush();
                } catch (Exception ignored) {
                }
                // 退出世界：重置清单会话（下次进服重新触发一次"未引用贴图清理"）
                com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.resetManifestSession();
                // 退出世界：清掉"最后打开的领域"记忆（重进世界后管理之书回到默认的列表第一个）
                com.example.darksoulsstylepatch.domain.client.DomainManager.clearLastOpenedDomain();
                // 退出世界：清空按服务器隔离的资源内存态（缓存文件保留），限制模式状态失效待服务器重发
                com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resetServerSession();
            }
            wasInWorld = isInWorld;

            // 本地清单防抖写盘（收到数据只标脏，攒够 1 秒才真正写一次，避免主线程被磁盘 IO 卡住）
            try {
                com.example.darksoulsstylepatch.domain.client.LocalDomainStore.tick();
            } catch (Exception ignored) {
            }

            EventHandler.onClientTick(client);
            HudRenderer.tick();

            // 领域魔杖输入处理
            com.example.darksoulsstylepatch.domain.client.DomainInputHandler.handleInput(client);

            KeyBinding openSettingsKey = ModKeyBindings.openSettingsKey;
            if (openSettingsKey.wasPressed() && client.currentScreen == null) {
                client.setScreen(new BiomeSettingsScreen());
            }
        });
    }

    private static void scanAndCacheDimensions(MinecraftClient mc) {
        try {
            List<String> dimensionIds = new ArrayList<>();
            Map<String, String> dimensionIdToName = new HashMap<>();

            if (mc.world != null) {
                var dimensionTypeRegistry = mc.world.getRegistryManager()
                        .getOrThrow(RegistryKeys.DIMENSION_TYPE);
                
                for (Identifier id : dimensionTypeRegistry.getIds()) {
                    String dimensionId = id.toString();
                    String displayName = HudRenderer.getDimensionName(id).getString();

                    dimensionIds.add(dimensionId);
                    dimensionIdToName.put(dimensionId, displayName);
                }
            }

            ModConfig.backgroundDisplayConfig.cachedDimensionIds = dimensionIds;
            ModConfig.backgroundDisplayConfig.dimensionIdToName = dimensionIdToName;

            validateCustomDimensionBackgrounds(dimensionIds);
            validateCustomDimensionConfigs(dimensionIds);
        } catch (Exception e) {
            System.err.println("[BBD] 维度扫描失败：" + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 强制重新扫描维度并清理无效的自定义维度。
     * 用于导入预设后调用，把预设里携带的、但当前游戏不存在的维度（如其他 mod 的维度）清理掉。
     * 若当前在世界中则立即扫描；否则只重置标志，等进入世界后自动扫描清理。
     */
    public static void forceRescanDimensions() {
        dimensionsScanned = false;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world != null) {
            scanAndCacheDimensions(mc);
            dimensionsScanned = true;
        }
    }
    
    private static void validateCustomDimensionBackgrounds(List<String> validIds) {
        List<ModConfig.CustomDimensionBackground> validCustoms = new ArrayList<>();
        for (ModConfig.CustomDimensionBackground custom : ModConfig.backgroundDisplayConfig.customDimensionBackgrounds) {
            if (validIds.contains(custom.dimensionId)) {
                validCustoms.add(custom);
            }
        }
        ModConfig.backgroundDisplayConfig.customDimensionBackgrounds = validCustoms;
        ModConfig.saveConfig();
    }

    private static void validateCustomDimensionConfigs(List<String> validIds) {
        // 清理维度显示配置中的无效自定义维度
        List<ModConfig.DimensionDisplayConfig.CustomDimensionConfig> validDimensionConfigs = new ArrayList<>();
        for (ModConfig.DimensionDisplayConfig.CustomDimensionConfig custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
            if (validIds.contains(custom.dimensionId)) {
                validDimensionConfigs.add(custom);
            }
        }
        ModConfig.dimensionDisplayConfig.customDimensionConfigs = validDimensionConfigs;

        // 清理音效显示配置中的无效自定义维度
        List<ModConfig.CustomDimensionSound> validSoundConfigs = new ArrayList<>();
        for (ModConfig.CustomDimensionSound custom : ModConfig.soundDisplayConfig.customDimensionSounds) {
            if (validIds.contains(custom.dimensionId)) {
                validSoundConfigs.add(custom);
            }
        }
        ModConfig.soundDisplayConfig.customDimensionSounds = validSoundConfigs;

        ModConfig.saveConfig();
    }

    /**
     * 清理当前 ModConfig 中所有无效的自定义维度配置。
     * 用于切换预设（loadPreset）后调用，把预设里携带的、但当前游戏不存在的维度清理掉。
     * 直接从当前世界的注册表获取真实维度集合（不依赖 cachedDimensionIds 缓存）。
     */
    public static void cleanInvalidCustomDimensions() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.world == null) return;
            var dimensionTypeRegistry = mc.world.getRegistryManager()
                    .getOrThrow(RegistryKeys.DIMENSION_TYPE);
            List<String> validIds = new ArrayList<>();
            for (Identifier id : dimensionTypeRegistry.getIds()) {
                validIds.add(id.toString());
            }

            // 清洗预设复制过来的 cachedDimensionIds / dimensionIdToName（同上 shared 逻辑）
            List<String> newCachedIds = new ArrayList<>();
            for (String id : ModConfig.backgroundDisplayConfig.cachedDimensionIds) {
                if (validIds.contains(id)) {
                    newCachedIds.add(id);
                }
            }
            ModConfig.backgroundDisplayConfig.cachedDimensionIds = newCachedIds;

            java.util.Map<String, String> newIdToName = new java.util.HashMap<>();
            for (var entry : ModConfig.backgroundDisplayConfig.dimensionIdToName.entrySet()) {
                if (validIds.contains(entry.getKey())) {
                    newIdToName.put(entry.getKey(), entry.getValue());
                }
            }
            ModConfig.backgroundDisplayConfig.dimensionIdToName = newIdToName;

            validateCustomDimensionBackgrounds(validIds);
            validateCustomDimensionConfigs(validIds);
            ModConfig.saveConfig();
        } catch (Exception e) {
            System.err.println("[BBD] 自定义维度清理失败：" + e.getMessage());
            e.printStackTrace();
        }
    }
}
