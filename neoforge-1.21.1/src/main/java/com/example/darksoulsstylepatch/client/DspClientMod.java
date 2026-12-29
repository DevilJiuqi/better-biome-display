package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.EventHandler;
import com.example.darksoulsstylepatch.config.ModConfig;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.dimension.DimensionType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.loading.FMLPaths;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DspClientMod {
    private static boolean wasInWorld = false;
    private static boolean dimensionsScanned = false;

    /**
     * 由 @Mod 主入口调用，注册所有客户端事件。
     * MOD 总线：FMLClientSetupEvent（初始化）、RegisterKeyMappingsEvent（按键）
     * 游戏总线：TickEvent（客户端 tick）
     */
    public static void init(IEventBus modEventBus) {
        modEventBus.addListener(DspClientMod::onClientSetup);
        modEventBus.addListener(DspClientMod::onRegisterKeyMappings);
        NeoForge.EVENT_BUS.addListener(DspClientMod::onClientTick);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        HudRenderer.register();

        event.enqueueWork(() -> {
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
                File fontFolder = new File(FMLPaths.GAMEDIR.get().toFile(), "config/better-biome-display/fonts/");
                ModConfig.scanFontFolder(fontFolder.getAbsolutePath());
            } catch (Exception e) {
                System.err.println("[BBD] 扫描字体文件夹失败：" + e.getMessage());
                e.printStackTrace();
                ModConfig.availableFonts.clear();
                ModConfig.availableFonts.add("默认");
            }
        });
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        ModKeyBindings.register(event);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        boolean isInWorld = client.level != null && client.player != null;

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

        KeyMapping openSettingsKey = ModKeyBindings.openSettingsKey;
        if (openSettingsKey != null && openSettingsKey.consumeClick() && client.screen == null) {
            client.setScreen(new BiomeSettingsScreen());
        }
    }

    private static void scanAndCacheDimensions(Minecraft mc) {
        try {
            List<String> dimensionIds = new ArrayList<>();
            Map<String, String> dimensionIdToName = new HashMap<>();

            // 优先使用当前世界的注册表（包含服务器自定义维度）；
            // 若不在世界中（菜单界面/预设导入时），回退到内置注册表，
            // 这样导入预设后也能立即扫描并清理掉当前游戏不存在的维度。
            RegistryAccess registryAccess = (mc.level != null)
                    ? mc.level.registryAccess()
                    : RegistryAccess.fromRegistryOfRegistries(net.minecraft.core.registries.BuiltInRegistries.REGISTRY);

            Registry<?> dimensionTypeRegistry = registryAccess.registryOrThrow(Registries.DIMENSION_TYPE);

            for (ResourceLocation id : dimensionTypeRegistry.keySet()) {
                String dimensionId = id.toString();
                String displayName = HudRenderer.getDimensionName(id).getString();

                dimensionIds.add(dimensionId);
                dimensionIdToName.put(dimensionId, displayName);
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
     */
    public static void forceRescanDimensions() {
        dimensionsScanned = false;
        Minecraft mc = Minecraft.getInstance();
        scanAndCacheDimensions(mc);
        dimensionsScanned = true;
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
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return;
            Registry<DimensionType> dimensionTypeRegistry = mc.level.registryAccess()
                    .registryOrThrow(Registries.DIMENSION_TYPE);
            List<String> validIds = new ArrayList<>();
            for (ResourceLocation id : dimensionTypeRegistry.keySet()) {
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

            // 清洗用户手动添加的自定义维度配置
            validateCustomDimensionBackgrounds(validIds);
            validateCustomDimensionConfigs(validIds);
            ModConfig.saveConfig();
        } catch (Exception e) {
            System.err.println("[BBD] 自定义维度清理失败：" + e.getMessage());
            e.printStackTrace();
        }
    }
}
