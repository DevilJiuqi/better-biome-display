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

    @Override
    public void onInitializeClient() {
        HudRenderer.register();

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
            }
            wasInWorld = isInWorld;

            EventHandler.onClientTick(client);
            HudRenderer.tick();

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
                        .get(RegistryKeys.DIMENSION_TYPE);
                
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

    /**
     * 清理当前 ModConfig 中所有无效的自定义维度配置。
     * 用于切换预设（loadPreset）后调用，把预设里携带的、但当前游戏不存在的维度清理掉。
     * 不依赖 cachedDimensionIds（在菜单场景 cachedDimensionIds 为空时也能工作），
     * 直接从 mc.world 或内置注册表获取当前游戏的真实维度集合。
     */
    public static void cleanInvalidCustomDimensions() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.world == null) return;
            var dimensionTypeRegistry = mc.world.getRegistryManager()
                    .get(RegistryKeys.DIMENSION_TYPE);
            List<String> validIds = new ArrayList<>();
            for (Identifier id : dimensionTypeRegistry.getIds()) {
                validIds.add(id.toString());
            }

            // 清洗预设复制过来的 cachedDimensionIds / dimensionIdToName。
            // 注意：这两个字段会被保存进预设，并在切换预设时通过 copyBackgroundConfig
            // 覆盖当前值。若预设生成于装有其他 mod 的游戏，这里就会带上该 mod 的维度
            // （如 aerialhell），导致参数切换表（buildDimensionOptions 读 cachedDimensionIds）
            // 错误显示。此处按当前世界注册表过滤。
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
}
