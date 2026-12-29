package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.config.ModConfig;
import com.example.darksoulsstylepatch.domain.Domain;

import java.util.Objects;
import java.util.UUID;

/**
 * 设置界面的"本次编辑会话"快照（跨三个模块共享）。
 *
 * 背景：字体/背景/音效三个设置界面是独立的 Screen，切模块会新建界面。
 * 以前每个界面各自保存 originalConfig 等快照，导致：
 *  - 切模块后新界面的"原始快照"变成切换时的状态，取消回退不到打开设置界面时；
 *  - 领域模式下"我的列表"返回时会把界面里的 domain 换回服务器旧对象，丢掉未保存改动。
 *
 * 现在整个编辑会话只拍一次快照（直到确认/取消/关闭才结束），三个界面共用：
 *  - 领域模式：保存该领域三套参数（字体/背景/音效）的深拷贝；
 *  - 全局模式：保存五套全局配置的深拷贝；
 *  - 切模块复用同一份快照；切换编辑目标领域时重新拍一份（丢弃旧领域的临时改动）。
 */
public final class SettingsEditSession {

    private SettingsEditSession() {}

    private static boolean active = false;
    private static boolean domainMode = false;
    private static UUID domainId = null;
    /** 模块切换标记：切模块前打上，目标界面构造时消费；未标记表示重新打开设置界面。 */
    private static boolean moduleSwitchMark = false;
    /** 本次会话内用户是否手动选过字体（跨"字体页→别的模块→字体页"保留）。 */
    private static boolean fontTouched = false;

    // 领域模式快照
    private static ModConfig.BiomeDisplayConfig domainText = null;
    private static ModConfig.BiomeBackgroundConfig domainBg = null;
    private static ModConfig.BiomeSoundConfig domainSnd = null;

    // 全局模式快照
    private static ModConfig.BiomeDisplayConfig gBiomeDisplay = null;
    private static ModConfig.DimensionDisplayConfig gDimDisplay = null;
    private static ModConfig.BackgroundDisplayConfig gBgDisplay = null;
    private static ModConfig.SoundDisplayConfig gSndDisplay = null;
    private static ModConfig.FontConfig gFont = null;

    private static final com.google.gson.Gson GSON = new com.google.gson.Gson();

    private static ModConfig.FontConfig copyFont(ModConfig.FontConfig src) {
        if (src == null) return null;
        ModConfig.FontConfig copy = new ModConfig.FontConfig();
        copy.selectedFont = src.selectedFont;
        copy.fontResolution = src.fontResolution;
        return copy;
    }

    private static ModConfig.BiomeBackgroundConfig copyDomainBg(ModConfig.BiomeBackgroundConfig src) {
        if (src == null) return null;
        try {
            return GSON.fromJson(GSON.toJson(src), ModConfig.BiomeBackgroundConfig.class);
        } catch (Exception e) {
            return src; // 极端兜底：深拷贝失败至少不丢数据
        }
    }

    private static ModConfig.BiomeSoundConfig copyDomainSnd(ModConfig.BiomeSoundConfig src) {
        if (src == null) return null;
        try {
            return GSON.fromJson(GSON.toJson(src), ModConfig.BiomeSoundConfig.class);
        } catch (Exception e) {
            return src;
        }
    }

    /** 切模块前调用：让目标界面复用当前会话快照，而不是重新拍。 */
    public static void markModuleSwitch() {
        moduleSwitchMark = true;
    }

    private static boolean consumeModuleSwitch() {
        boolean b = moduleSwitchMark;
        moduleSwitchMark = false;
        return b;
    }

    /** 全局模式界面构造时调用：切模块复用，否则开启新会话。 */
    public static void ensureGlobalSession() {
        boolean reuse = consumeModuleSwitch() && active && !domainMode;
        if (reuse) return;
        startGlobal();
    }

    /** 领域模式界面构造时调用：切模块且同一领域才复用，否则开启新领域会话。 */
    public static void ensureDomainSession(Domain d) {
        if (d == null) {
            clear();
            return;
        }
        boolean reuse = consumeModuleSwitch() && active && domainMode && Objects.equals(domainId, d.id);
        if (reuse) return;
        startDomain(d);
    }

    public static void startGlobal() {
        active = true;
        domainMode = false;
        domainId = null;
        fontTouched = false;
        moduleSwitchMark = false;
        domainText = null;
        domainBg = null;
        domainSnd = null;
        gBiomeDisplay = ModConfig.copyBiomeConfig(ModConfig.biomeDisplayConfig);
        gDimDisplay = ModConfig.copyDimensionConfig(ModConfig.dimensionDisplayConfig);
        gBgDisplay = ModConfig.copyBackgroundConfig(ModConfig.backgroundDisplayConfig);
        gSndDisplay = ModConfig.copySoundConfig(ModConfig.soundDisplayConfig);
        gFont = copyFont(ModConfig.fontConfig);
    }

    /** 开始（或切换目标领域时重置）一个领域会话快照。 */
    public static void startDomain(Domain d) {
        active = true;
        domainMode = true;
        domainId = d == null ? null : d.id;
        fontTouched = false;
        moduleSwitchMark = false;
        gBiomeDisplay = null;
        gDimDisplay = null;
        gBgDisplay = null;
        gSndDisplay = null;
        gFont = null;
        domainText = d == null || d.textConfig == null ? null : ModConfig.copyBiomeConfig(d.textConfig);
        domainBg = d == null || d.backgroundConfig == null ? null : copyDomainBg(d.backgroundConfig);
        domainSnd = d == null || d.soundConfig == null ? null : copyDomainSnd(d.soundConfig);
    }

    /** 界面从"我的列表"重绑到服务器最新对象后，把会话基线同步成最新数据。 */
    public static void updateDomainBaseline(Domain d) {
        if (!active || !domainMode || d == null || !Objects.equals(domainId, d.id)) return;
        domainText = d.textConfig == null ? null : ModConfig.copyBiomeConfig(d.textConfig);
        domainBg = d.backgroundConfig == null ? null : copyDomainBg(d.backgroundConfig);
        domainSnd = d.soundConfig == null ? null : copyDomainSnd(d.soundConfig);
        fontTouched = false;
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean isDomainSessionFor(Domain d) {
        return active && domainMode && d != null && Objects.equals(domainId, d.id);
    }

    public static void markFontTouched() {
        fontTouched = true;
    }

    public static boolean isFontTouched() {
        return fontTouched;
    }

    public static ModConfig.BiomeDisplayConfig getDomainTextSnapshot() {
        return domainText;
    }

    public static ModConfig.BiomeBackgroundConfig getDomainBackgroundSnapshot() {
        return domainBg;
    }

    public static ModConfig.BiomeSoundConfig getDomainSoundSnapshot() {
        return domainSnd;
    }

    private static boolean jsonEq(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        try {
            return GSON.toJson(a).equals(GSON.toJson(b));
        } catch (Exception e) {
            return false;
        }
    }

    /** 领域三套参数和会话快照相比，是否有任何未保存改动。 */
    public static boolean domainEdited(Domain d) {
        if (d == null || !active || !domainMode || !Objects.equals(domainId, d.id)) return false;
        return !jsonEq(d.textConfig, domainText)
                || !jsonEq(d.backgroundConfig, domainBg)
                || !jsonEq(d.soundConfig, domainSnd);
    }

    /** 还原领域三套参数到会话快照（取消按钮用）。 */
    public static void restoreDomain(Domain d) {
        if (d == null) return;
        if (domainText != null) d.textConfig = ModConfig.copyBiomeConfig(domainText);
        if (domainBg != null) d.backgroundConfig = copyDomainBg(domainBg);
        if (domainSnd != null) d.soundConfig = copyDomainSnd(domainSnd);
    }

    /** 还原全局五套配置到会话快照（取消按钮用）。 */
    public static void restoreGlobal() {
        if (gBiomeDisplay != null) ModConfig.biomeDisplayConfig = ModConfig.copyBiomeConfig(gBiomeDisplay);
        if (gDimDisplay != null) ModConfig.dimensionDisplayConfig = ModConfig.copyDimensionConfig(gDimDisplay);
        if (gBgDisplay != null) ModConfig.backgroundDisplayConfig = ModConfig.copyBackgroundConfig(gBgDisplay);
        if (gSndDisplay != null) ModConfig.soundDisplayConfig = ModConfig.copySoundConfig(gSndDisplay);
        if (gFont != null) ModConfig.fontConfig = copyFont(gFont);
    }

    /** 结束本次会话（确认/取消/关闭后调用）。 */
    public static void end() {
        clear();
    }

    private static void clear() {
        active = false;
        domainMode = false;
        domainId = null;
        fontTouched = false;
        moduleSwitchMark = false;
        domainText = null;
        domainBg = null;
        domainSnd = null;
        gBiomeDisplay = null;
        gDimDisplay = null;
        gBgDisplay = null;
        gSndDisplay = null;
        gFont = null;
    }
}
