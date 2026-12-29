package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.config.ModConfig;

/**
 * 全局设置界面的"本次编辑会话"快照（字体/背景/音效三个界面共享）。
 * 切模块时复用同一份快照；任意一页确认/取消时结束会话。
 */
public final class SettingsEditSession {

    private SettingsEditSession() {}

    private static boolean active = false;
    private static boolean moduleSwitchMark = false;

    private static ModConfig.BiomeDisplayConfig gBiomeDisplay = null;
    private static ModConfig.DimensionDisplayConfig gDimDisplay = null;
    private static ModConfig.BackgroundDisplayConfig gBgDisplay = null;
    private static ModConfig.SoundDisplayConfig gSndDisplay = null;
    private static ModConfig.FontConfig gFont = null;

    private static ModConfig.FontConfig copyFont(ModConfig.FontConfig src) {
        if (src == null) return null;
        ModConfig.FontConfig copy = new ModConfig.FontConfig();
        copy.selectedFont = src.selectedFont;
        copy.fontResolution = src.fontResolution;
        return copy;
    }

    /** 切模块前调用：让目标界面复用当前会话快照，而不是重新拍。 */
    public static void markModuleSwitch() {
        moduleSwitchMark = true;
    }

    /** 界面构造时调用：切模块复用，否则开启新会话。 */
    public static void ensureGlobalSession() {
        boolean reuse = moduleSwitchMark && active;
        moduleSwitchMark = false;
        if (reuse) return;
        startGlobal();
    }

    public static void startGlobal() {
        active = true;
        moduleSwitchMark = false;
        gBiomeDisplay = ModConfig.copyBiomeConfig(ModConfig.biomeDisplayConfig);
        gDimDisplay = ModConfig.copyDimensionConfig(ModConfig.dimensionDisplayConfig);
        gBgDisplay = ModConfig.copyBackgroundConfig(ModConfig.backgroundDisplayConfig);
        gSndDisplay = ModConfig.copySoundConfig(ModConfig.soundDisplayConfig);
        gFont = copyFont(ModConfig.fontConfig);
    }

    /** 还原全局五套配置到会话快照（取消用）。 */
    public static void restoreGlobal() {
        if (gBiomeDisplay != null) ModConfig.biomeDisplayConfig = ModConfig.copyBiomeConfig(gBiomeDisplay);
        if (gDimDisplay != null) ModConfig.dimensionDisplayConfig = ModConfig.copyDimensionConfig(gDimDisplay);
        if (gBgDisplay != null) ModConfig.backgroundDisplayConfig = ModConfig.copyBackgroundConfig(gBgDisplay);
        if (gSndDisplay != null) ModConfig.soundDisplayConfig = ModConfig.copySoundConfig(gSndDisplay);
        if (gFont != null) ModConfig.fontConfig = copyFont(gFont);
    }

    public static boolean isActive() {
        return active;
    }

    /** 结束本次会话（确认/取消/关闭后调用）。 */
    public static void end() {
        active = false;
        moduleSwitchMark = false;
        gBiomeDisplay = null;
        gDimDisplay = null;
        gBgDisplay = null;
        gSndDisplay = null;
        gFont = null;
    }
}
