package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.client.font.FontData;
import com.example.darksoulsstylepatch.client.font.FontLoader;
import com.example.darksoulsstylepatch.client.font.FontRenderer;
import com.example.darksoulsstylepatch.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.Font;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundSource;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import org.lwjgl.opengl.GL11;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.lang.ref.SoftReference;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.*;

public class HudRenderer {
    // ========== 群系模块状态 ==========
    private static final Queue<DisplayEntry> biomeQueue = new LinkedList<>();
    private static DisplayEntry biomeCurrentEntry = null;
    private static int biomeTimer = 0;
    private static long biomeDisplayStartTime = 0;
    private static DisplayEntry biomeFinalHudEntry = null;
    private static boolean biomeHasFinalHudWaiting = false;
    private static int biomeCooldownTimer = 0;
    private static boolean biomeIsCooling = false;
    private static DisplayEntry biomePendingCooledEntry = null;
    private static boolean biomeSkipFirstDisplay = true;
    private static int biomeFadeIn, biomeStay, biomeFadeOut, biomeTotal;
    private static long biomeFadeInMs, biomeStayMs, biomeFadeOutMs, biomeTotalMs;

    // ========== 维度模块状态 ==========
    private static final Queue<DisplayEntry> dimensionQueue = new LinkedList<>();
    private static DisplayEntry dimensionCurrentEntry = null;
    private static int dimensionTimer = 0;
    private static long dimensionDisplayStartTime = 0;
    private static DisplayEntry dimensionFinalHudEntry = null;
    private static boolean dimensionSoundPlayed = false;
    private static boolean dimensionHasFinalHudWaiting = false;
    private static int dimensionCooldownTimer = 0;
    private static boolean dimensionIsCooling = false;
    private static DisplayEntry dimensionPendingCooledEntry = null;
    private static boolean dimensionSkipFirstDisplay = true;
    private static int dimensionFadeIn, dimensionStay, dimensionFadeOut, dimensionTotal;
    private static long dimensionFadeInMs, dimensionStayMs, dimensionFadeOutMs, dimensionTotalMs;

    // ========== 背景模块状态 ==========
    private static final Queue<BackgroundDisplayEntry> biomeBackgroundQueue = new LinkedList<>();
    private static BackgroundDisplayEntry biomeBackgroundCurrentEntry = null;
    private static int biomeBackgroundTimer = 0;
    private static long biomeBackgroundDisplayStartTime = 0;
    private static BackgroundDisplayEntry biomeBackgroundFinalHudEntry = null;
    private static boolean biomeBackgroundHasFinalHudWaiting = false;
    private static int biomeBackgroundCooldownTimer = 0;
    private static boolean biomeBackgroundIsCooling = false;
    private static BackgroundDisplayEntry biomeBackgroundPendingCooledEntry = null;
    private static boolean biomeBackgroundSkipFirstDisplay = true;
    private static int biomeBackgroundFadeIn, biomeBackgroundStay, biomeBackgroundFadeOut, biomeBackgroundTotal;
    private static long biomeBackgroundFadeInMs, biomeBackgroundStayMs, biomeBackgroundFadeOutMs, biomeBackgroundTotalMs;

    private static final Queue<BackgroundDisplayEntry> dimensionBackgroundQueue = new LinkedList<>();
    private static BackgroundDisplayEntry dimensionBackgroundCurrentEntry = null;
    private static int dimensionBackgroundTimer = 0;
    private static long dimensionBackgroundDisplayStartTime = 0;
    private static BackgroundDisplayEntry dimensionBackgroundFinalHudEntry = null;
    private static boolean dimensionBackgroundHasFinalHudWaiting = false;
    private static int dimensionBackgroundCooldownTimer = 0;
    private static boolean dimensionBackgroundIsCooling = false;
    private static BackgroundDisplayEntry dimensionBackgroundPendingCooledEntry = null;
    private static boolean dimensionBackgroundSkipFirstDisplay = true;
    private static int dimensionBackgroundFadeIn, dimensionBackgroundStay, dimensionBackgroundFadeOut, dimensionBackgroundTotal;
    private static long dimensionBackgroundFadeInMs, dimensionBackgroundStayMs, dimensionBackgroundFadeOutMs, dimensionBackgroundTotalMs;

    // ========== 常驻显示模式状态（三阶段不透明度全100%时自动启用） ==========
    private static Component biomeConstantText = null;
    private static Component dimensionConstantText = null;
    private static boolean biomeBackgroundConstantActive = false;
    private static boolean dimensionBackgroundConstantActive = false;

    private static final int MAX_BACKGROUND_CACHE_SIZE_GAME = 50;
    private static final int MAX_BACKGROUND_CACHE_SIZE_SETTINGS = 10;
    private static final Map<String, ResourceLocation> BACKGROUND_TEXTURE_CACHE = Collections.synchronizedMap(new LinkedHashMap<String, ResourceLocation>(MAX_BACKGROUND_CACHE_SIZE_GAME, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ResourceLocation> eldest) {
            int maxSize = isInSettingsScreen ? MAX_BACKGROUND_CACHE_SIZE_SETTINGS : MAX_BACKGROUND_CACHE_SIZE_GAME;
            if (size() > maxSize) {
                BACKGROUND_IMAGE_SIZE_CACHE.remove(eldest.getKey());
                destroyTextureSafe(eldest.getValue());
                return true;
            }
            return false;
        }
    });

    /** 销毁一个 GL 纹理（异常/空值都吞掉，避免清理路径把游戏搞崩）。 */
    private static void destroyTextureSafe(ResourceLocation id) {
        if (id == null) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) mc.getTextureManager().release(id);
        } catch (Exception ignored) {
        }
    }

    /** 批量清空背景纹理缓存：先销毁 GL 纹理再清缓存表。 */
    private static void clearBackgroundTextureCache() {
        java.util.List<ResourceLocation> toDestroy;
        synchronized (BACKGROUND_TEXTURE_CACHE) {
            toDestroy = new java.util.ArrayList<>(BACKGROUND_TEXTURE_CACHE.values());
            BACKGROUND_TEXTURE_CACHE.clear();
        }
        BACKGROUND_IMAGE_SIZE_CACHE.clear();
        for (ResourceLocation id : toDestroy) {
            destroyTextureSafe(id);
        }
    }

    private static final Set<String> FAILED_BACKGROUND_IMAGES = Collections.synchronizedSet(new HashSet<>());
    
    private static final Map<String, ModConfig.DimensionBackgroundConfig> DIMENSION_BACKGROUND_CONFIG_CACHE = Collections.synchronizedMap(new HashMap<>());
    
    private static final Map<String, ModConfig.DimensionSoundConfig> DIMENSION_SOUND_CONFIG_CACHE = Collections.synchronizedMap(new HashMap<>());
    
    private static final Map<String, ModConfig.DimensionDisplayConfig> DIMENSION_DISPLAY_CONFIG_CACHE = Collections.synchronizedMap(new HashMap<>());
    
    private static final int MAX_SOUND_CACHE_SIZE = 20;
    private static final Map<String, SoftReference<AudioData>> SOUND_DATA_CACHE = Collections.synchronizedMap(new LinkedHashMap<String, SoftReference<AudioData>>(MAX_SOUND_CACHE_SIZE, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, SoftReference<AudioData>> eldest) {
            return size() > MAX_SOUND_CACHE_SIZE;
        }
    });
    
    private static final Set<String> FAILED_SOUND_FILES = Collections.synchronizedSet(new HashSet<>());
    
    private static class AudioData {
        byte[] pcmData;
        int channels;
        int sampleRate;
        
        AudioData(byte[] pcmData, int channels, int sampleRate) {
            this.pcmData = pcmData;
            this.channels = channels;
            this.sampleRate = sampleRate;
        }
    }
    
    private static final Map<String, int[]> BACKGROUND_IMAGE_SIZE_CACHE = Collections.synchronizedMap(new LinkedHashMap<String, int[]>(MAX_BACKGROUND_CACHE_SIZE_GAME, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, int[]> eldest) {
            int maxSize = isInSettingsScreen ? MAX_BACKGROUND_CACHE_SIZE_SETTINGS : MAX_BACKGROUND_CACHE_SIZE_GAME;
            return size() > maxSize;
        }
    });

    // 系统时间动画开关
    private static boolean useSystemTimeAnimation = true;

    // 防抖完成回调（两个模块共用一个，暂时保留兼容）
    private static Runnable debounceFinalHudCompleteCallback;

    // 标记是否在设置界面中
    public static boolean isInSettingsScreen = false;

    // ========== STB GPU字体系统（两个模块共享） ==========
    private static FontRenderer customFontRenderer;
    /** 字体渲染器缓存：最多保留 MAX_FONT_CACHE 个，超出时**退役**最久未用的（每个含 2×2048² NativeImage ≈32MB native 内存）。 */
    private static final int MAX_FONT_CACHE = 3;
    /** 待回收的字体渲染器（淘汰时**不当场释放**，统一到 tick 开头的安全点释放）。 */
    private static final java.util.List<FontRenderer> PENDING_FONT_DISPOSE =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    /**
     * 在**安全点**（tick 开头，渲染未进行中）统一释放已退役的字体渲染器。
     * 淘汰时当场 close 的话，渲染线程可能还在用它的 native 缓冲/纹理 → 等于"用已释放的内存"，
     * 会写坏 native 堆 → 之后随机崩（jemalloc 里的崩溃就是这么来的）。
     */
    private static void drainPendingFontDispose() {
        synchronized (PENDING_FONT_DISPOSE) {
            for (FontRenderer fr : PENDING_FONT_DISPOSE) {
                if (fr == null || fr == customFontRenderer) continue;
                try {
                    fr.close();
                } catch (Exception ignored) {
                }
            }
            PENDING_FONT_DISPOSE.clear();
        }
    }

    private static final Map<String, FontRenderer> FONT_CACHE = Collections.synchronizedMap(new java.util.LinkedHashMap<String, FontRenderer>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, FontRenderer> eldest) {
            if (size() <= MAX_FONT_CACHE) return false;
            // 淘汰最久未用：**不当场销毁**（此刻渲染线程可能还在用它）→ 交给 tick 开头的安全点释放
            FontRenderer old = eldest.getValue();
            if (old != null && old != customFontRenderer) {
                PENDING_FONT_DISPOSE.add(old);
            }
            return true;
        }
    });
    private static String currentLoadedFont = "默认";
    private static int currentLoadedResolution = 4;
    private static int currentLoadedOutlineThickness = 0;
    private static boolean lazyLoadAttempted = false;
    /** 已判定"本地没有这个字体/加载失败"的缓存键：避免每帧重复读盘与刷日志。 */
    private static final java.util.Set<String> WARNED_MISSING_FONTS =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    /** 字体加载失败冷却表（key → 冷却结束时间）。 */
    private static final java.util.Map<String, Long> FONT_MISS_COOLDOWN = new java.util.HashMap<>();
    private static final long FONT_MISS_COOLDOWN_MS = 10_000L;

    // delta时间获取方法缓存
    private static Method deltaMethod = null;
    private static boolean isFloatDelta = false;

    // 缓存屏幕中心坐标
    private static int cachedScreenCenterX = 0;
    private static int cachedScreenCenterY = 0;
    private static long lastScreenResizeTime = 0;

    // 配置值缓存优化
    private static boolean configValuesNeedUpdate = true;

    // ========== 音效模块状态 ==========
    private static int biomeSoundCooldownTimer = 0;
    private static boolean biomeSoundIsCooling = false;
    private static int dimensionSoundCooldownTimer = 0;
    private static boolean dimensionSoundIsCooling = false;
    private static boolean dimensionChangedRecently = false;
    private static long dimensionChangedTime = 0;

    // ========== 自定义音效播放控制（单通道 / 直接打断 / 无播放队列 / 无淡入淡出） ==========
    private enum SoundKind { BIOME, DIMENSION, PREVIEW }

    private static final long SOUND_POLL_MS = 50L;
    private static final Object SOUND_SOURCE_LOCK = new Object();
    private static final Object SOUND_DECODE_LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicLong SOUND_TOKEN_SEQ =
            new java.util.concurrent.atomic.AtomicLong();
    private static volatile long soundActiveToken = 0L;
    private static volatile long soundPlayingToken = 0L;
    private static volatile int soundPlayingSourceId = 0;

    private static final class SoundRequest {
        final long token;
        final SoundKind kind;
        final File soundFile;
        final String cacheKey;
        final float volume;
        final float gameVolume;
        final long delayMs;
        final Runnable onComplete;

        SoundRequest(long token, SoundKind kind, File soundFile, float volume,
                     float gameVolume, long delayMs, Runnable onComplete) {
            this.token = token;
            this.kind = kind;
            this.soundFile = soundFile;
            this.cacheKey = soundFile.getAbsolutePath();
            this.volume = volume;
            this.gameVolume = gameVolume;
            this.delayMs = delayMs;
            this.onComplete = onComplete;
        }
    }

    /** 上次见到的本地资源上限配置版本（client-limits.json 变化时批量失效背景/字体的旧缓存与失败记忆）。 */
    private static long lastResourceLimitsVersion = -1L;

    public static void markConfigDirty() {
        configValuesNeedUpdate = true;
        DIMENSION_BACKGROUND_CONFIG_CACHE.clear();
        DIMENSION_SOUND_CONFIG_CACHE.clear();
        DIMENSION_DISPLAY_CONFIG_CACHE.clear();
    }
    
    public static void clearDimensionDisplayConfigCache() {
        DIMENSION_DISPLAY_CONFIG_CACHE.clear();
    }

    // ========== 预览动画相关 ==========
    public static boolean isPreviewingAnimation = false;
    public static long previewStartTime = 0;
    private static boolean previewLoop = false;

    // 显示条目
    private static class DisplayEntry {
        Component text;
        boolean isDebounceFinal;
        int delayTicks;
        long delayMs;

        public DisplayEntry(Component text, boolean isDebounceFinal, int delayTicks) {
            this.text = text;
            this.isDebounceFinal = isDebounceFinal;
            this.delayTicks = delayTicks;
            this.delayMs = delayTicks * 50L;
        }
    }

    // 背景显示条目
    private static class BackgroundDisplayEntry {
        String dimensionId;
        boolean isDebounceFinal;
        int delayTicks;
        long delayMs;
        
        long startTimeNanos;
        float accumulatedProgress;

        public BackgroundDisplayEntry(String dimensionId, boolean isDebounceFinal, int delayTicks) {
            this.dimensionId = dimensionId;
            this.isDebounceFinal = isDebounceFinal;
            this.delayTicks = delayTicks;
            this.delayMs = delayTicks * 50L;
            this.startTimeNanos = 0;
            this.accumulatedProgress = 0.0f;
        }
    }

    public static void register() {
        // NeoForge 1.21.1：监听 HUD 渲染事件（RenderGuiEvent.Post）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(HudRenderer::onRenderGui);
        reloadCustomFont();
    }

    private static void onRenderGui(net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
        GuiGraphics context = event.getGuiGraphics();
        if (configValuesNeedUpdate) {
            updateAllConfigValues();
            configValuesNeedUpdate = false;
        }
        if (!isPreviewingAnimation) {
            float delta = event.getPartialTick().getGameTimeDeltaPartialTick(true);
            render(context, delta);
        }
    }

    // 自动探测并获取delta时间
    private static float getDeltaTime(Object tickCounterObj) {
        if (isFloatDelta) {
            return (Float) tickCounterObj;
        }
        if (deltaMethod != null) {
            try {
                return (float) deltaMethod.invoke(tickCounterObj);
            } catch (Exception e) {
                return 0;
            }
        }
        if (tickCounterObj instanceof Float) {
            isFloatDelta = true;
            return (Float) tickCounterObj;
        }
        String[] methodNames = {
                "getTickDelta", "tickDelta",
                "getTickDelta(boolean)", "gameTimeDeltaPartialTick(boolean)"
        };
        for (String methodName : methodNames) {
            try {
                if (methodName.contains("(boolean)")) {
                    String realMethodName = methodName.replace("(boolean)", "");
                    deltaMethod = tickCounterObj.getClass().getMethod(realMethodName, boolean.class);
                    return (float) deltaMethod.invoke(tickCounterObj, false);
                } else {
                    deltaMethod = tickCounterObj.getClass().getMethod(methodName);
                    return (float) deltaMethod.invoke(tickCounterObj);
                }
            } catch (Exception ignored) {}
        }
        return 0;
    }

    // ========== 清晰度/描边"拖动冻结 + 停稳后只重载一次"（防高频重光栅化崩 native）==========
    /** 拖动清晰度/描边期间冻结字体重载（只沿用当前渲染器画预览）。 */
    public static volatile boolean freezeFontReload = false;
    /** 最后一次参数变化时间 + 等待时长（毫秒）：到点由 tick() 解冻并重载一次。 */
    private static long pendingFontReloadAtMs = 0L;
    /**
     * [冻结期用] 每个字体名"最近一次成功显示"的渲染器。
     * 预览是"同一帧先画维度、后画群系、共用同一个渲染器"，若把冻结理解成"谁都不许换"，
     * 后画的群系字体就会残留给维度用（维度字体变成群系字体 ✗）。
     * 所以冻结期改为：能命中已有渲染器就**换指针**（零光栅化 ✔），命中不了就退回该字体上次的样子 ✔。
     */
    private static final java.util.Map<String, FontRenderer> LAST_FONT_RENDERER = new java.util.HashMap<>();

    /** 清晰度/描边滑块每次变化时调用：**拖动中冻结**，停稳 250ms 后统一重载一次。 */
    public static void requestFontReloadAfterStop() {
        freezeFontReload = true;
        pendingFontReloadAtMs = System.currentTimeMillis() + 250L;
    }

    /**
     * 本地资源上限（client-limits.json）变化时的统一失效处理：
     * 背景清失败标记+销毁纹理缓存；字体清渲染器缓存与当前字体（统一走安全点释放），下一帧按新上限重检。
     */
    private static void checkResourceLimitsChanged() {
        long version = com.example.darksoulsstylepatch.config.ResourceValidator.getLimitsVersion();
        if (version == lastResourceLimitsVersion) return;
        lastResourceLimitsVersion = version;
        if (version <= 1L) return;
        try {
            FAILED_BACKGROUND_IMAGES.clear();
            clearBackgroundTextureCache();
        } catch (Exception ignored) {
        }
        try {
            retireAllFontRenderers();
        } catch (Exception ignored) {
        }
    }

    /** 把所有已缓存字体渲染器与当前字体放入安全点待释放列表，并重置加载状态。 */
    private static void retireAllFontRenderers() {
        java.util.List<FontRenderer> toRetire = new java.util.ArrayList<>();
        synchronized (FONT_CACHE) {
            for (FontRenderer fr : FONT_CACHE.values()) {
                if (fr != null) toRetire.add(fr);
            }
            FONT_CACHE.clear();
        }
        if (customFontRenderer != null) toRetire.add(customFontRenderer);
        synchronized (PENDING_FONT_DISPOSE) {
            for (FontRenderer fr : toRetire) {
                if (fr != null && !PENDING_FONT_DISPOSE.contains(fr)) {
                    PENDING_FONT_DISPOSE.add(fr);
                }
            }
        }
        LAST_FONT_RENDERER.clear();
        customFontRenderer = null;
        invalidateFontState();
    }

    // 游戏刻更新（两个模块都更新）
    public static void tick() {
        // 本地资源上限配置改动 → 失效旧缓存/字体（只在版本变化时执行）
        try {
            checkResourceLimitsChanged();
        } catch (Exception ignored) {
        }
        // 安全点：统一释放上一 tick 淘汰掉的字体渲染器（避免渲染线程正在用时被关掉 → native 堆坏）
        try {
            drainPendingFontDispose();
        } catch (Exception ignored) {
        }
        // 停稳 → 解冻 + 只重载一次
        if (pendingFontReloadAtMs > 0 && System.currentTimeMillis() >= pendingFontReloadAtMs) {
            pendingFontReloadAtMs = 0L;
            freezeFontReload = false;
            invalidateFontState();
            reloadCustomFont();
        }
        if (!isPreviewingAnimation) {
            // 更新群系模块
            if (biomeCurrentEntry != null) {
                biomeTimer++;
            }
            if (ModConfig.biomeDisplayConfig.cooldownEnabled && biomeIsCooling && biomeCooldownTimer > 0) {
                biomeCooldownTimer--;
                if (biomeCooldownTimer == 0) {
                    biomeIsCooling = false;
                }
            }

            // 更新维度模块
            if (dimensionCurrentEntry != null) {
                dimensionTimer++;
            }
            if (ModConfig.dimensionDisplayConfig.cooldownEnabled && dimensionIsCooling && dimensionCooldownTimer > 0) {
                dimensionCooldownTimer--;
                if (dimensionCooldownTimer == 0) {
                    dimensionIsCooling = false;
                }
            }

            // 更新群系背景模块
            if (biomeBackgroundCurrentEntry != null) {
                biomeBackgroundTimer++;
            }
            if (ModConfig.backgroundDisplayConfig.biomeBackground.cooldownEnabled && biomeBackgroundIsCooling && biomeBackgroundCooldownTimer > 0) {
                biomeBackgroundCooldownTimer--;
                if (biomeBackgroundCooldownTimer == 0) {
                    biomeBackgroundIsCooling = false;
                }
            }

            // 更新维度背景模块
            if (dimensionBackgroundCurrentEntry != null) {
                dimensionBackgroundTimer++;
            }
            String currentDimId = dimensionBackgroundCurrentEntry != null ? 
                dimensionBackgroundCurrentEntry.dimensionId : "";
            ModConfig.DimensionBackgroundConfig dimBgConfig = getDimensionBackgroundConfig(currentDimId);
            if (dimBgConfig.cooldownEnabled && dimensionBackgroundIsCooling && dimensionBackgroundCooldownTimer > 0) {
                dimensionBackgroundCooldownTimer--;
                if (dimensionBackgroundCooldownTimer == 0) {
                    dimensionBackgroundIsCooling = false;
                }
            }

            // 更新群系音效冷却
            if (ModConfig.soundDisplayConfig.biomeSound.cooldown > 0 && biomeSoundIsCooling && biomeSoundCooldownTimer > 0) {
                biomeSoundCooldownTimer--;
                if (biomeSoundCooldownTimer == 0) {
                    biomeSoundIsCooling = false;
                }
            }

            // 更新维度音效冷却
            if (ModConfig.soundDisplayConfig.dimensionSound.cooldown > 0 && dimensionSoundIsCooling && dimensionSoundCooldownTimer > 0) {
                dimensionSoundCooldownTimer--;
                if (dimensionSoundCooldownTimer == 0) {
                    dimensionSoundIsCooling = false;
                }
            }

            // 检查维度变化是否过期
            if (dimensionChangedRecently && System.currentTimeMillis() - dimensionChangedTime > 1000) {
                dimensionChangedRecently = false;
            }
        }

        // 每秒更新一次屏幕中心坐标
        long currentTime = System.currentTimeMillis();
        if (currentTime - lastScreenResizeTime > 1000) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.getWindow() != null) {
                cachedScreenCenterX = mc.getWindow().getGuiScaledWidth() / 2;
                cachedScreenCenterY = mc.getWindow().getGuiScaledHeight() / 2;
            }
            lastScreenResizeTime = currentTime;
        }
    }

    // ========== 群系显示方法 ==========
    public static void showBiome(Component text, boolean isDebounceFinal) {
        if (!isBiomeTextConstant() && biomeSkipFirstDisplay && !isDebounceFinal) {
            biomeSkipFirstDisplay = false;
            return;
        }
        if (isDebounceFinal) {
            return;
        }
        if (isBiomeTextConstant()) {
            biomeConstantText = text;
            biomeQueue.clear();
            biomeFinalHudEntry = null;
            biomeHasFinalHudWaiting = false;
            biomeCurrentEntry = null;
            return;
        }
        if (ModConfig.biomeDisplayConfig.cooldownEnabled) {
            if (biomeIsCooling || biomeCurrentEntry != null) {
                return;
            }
        }
        int delayTicks = ModConfig.biomeDisplayConfig.getDisplayDelayInTicks();
        biomeQueue.add(new DisplayEntry(text, false, delayTicks));
    }

    public static void showBiome(Component text) {
        showBiome(text, false);
    }

    public static void showBiomeFinalHud(Component text) {
        if (isBiomeTextConstant()) {
            biomeConstantText = text;
            biomeQueue.clear();
            biomeFinalHudEntry = null;
            biomeHasFinalHudWaiting = false;
            biomeCurrentEntry = null;
            return;
        }
        if (ModConfig.biomeDisplayConfig.cooldownEnabled) {
            if (biomeIsCooling || biomeCurrentEntry != null) {
                return;
            }
        }
        biomeFinalHudEntry = new DisplayEntry(text, true, 0);
        biomeHasFinalHudWaiting = true;
    }

    // ========== 维度显示方法 ==========
    public static void showDimension(Component text, boolean isDebounceFinal) {
        if (!isDimensionTextConstant() && dimensionSkipFirstDisplay && !isDebounceFinal) {
            dimensionSkipFirstDisplay = false;
            return;
        }
        if (isDimensionTextConstant()) {
            boolean changed = dimensionConstantText == null || !dimensionConstantText.getString().equals(text.getString());
            dimensionConstantText = text;
            dimensionQueue.clear();
            dimensionFinalHudEntry = null;
            dimensionHasFinalHudWaiting = false;
            dimensionCurrentEntry = null;
            if (changed) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) {
                    playDimensionSound(mc.level.dimension().location().toString());
                }
            }
            return;
        }
        if (isDebounceFinal) {
            return;
        }
        int delayTicks = ModConfig.dimensionDisplayConfig.getDisplayDelayInTicks();
        dimensionQueue.add(new DisplayEntry(text, false, delayTicks));
    }

    public static void showDimension(Component text) {
        showDimension(text, false);
    }

    public static void showDimensionFinalHud(Component text) {
        if (isDimensionTextConstant()) {
            boolean changed = dimensionConstantText == null || !dimensionConstantText.getString().equals(text.getString());
            dimensionConstantText = text;
            dimensionQueue.clear();
            dimensionFinalHudEntry = null;
            dimensionHasFinalHudWaiting = false;
            dimensionCurrentEntry = null;
            if (changed) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) {
                    playDimensionSound(mc.level.dimension().location().toString());
                }
            }
            return;
        }
        dimensionFinalHudEntry = new DisplayEntry(text, true, 0);
        dimensionHasFinalHudWaiting = true;
    }

    // ========== 背景显示方法 ==========
    public static void showBiomeBackground(boolean isDebounceFinal) {
        if (biomeBackgroundSkipFirstDisplay && !isDebounceFinal) {
            biomeBackgroundSkipFirstDisplay = false;
            return;
        }
        if (isDebounceFinal) {
            return;
        }
        if (isBiomeBackgroundConstant()) {
            biomeBackgroundConstantActive = true;
            biomeBackgroundQueue.clear();
            biomeBackgroundFinalHudEntry = null;
            biomeBackgroundHasFinalHudWaiting = false;
            biomeBackgroundCurrentEntry = null;
            return;
        }
        if (ModConfig.backgroundDisplayConfig.biomeBackground.cooldownEnabled) {
            if (biomeBackgroundIsCooling || biomeBackgroundCurrentEntry != null) {
                return;
            }
        }
        int delayTicks = ModConfig.backgroundDisplayConfig.biomeBackground.getDisplayDelayInTicks();
        biomeBackgroundQueue.add(new BackgroundDisplayEntry("", false, delayTicks));
    }

    public static void showBiomeBackground() {
        showBiomeBackground(false);
    }

    public static void showBiomeBackgroundFinalHud() {
        if (isBiomeBackgroundConstant()) {
            biomeBackgroundConstantActive = true;
            biomeBackgroundQueue.clear();
            biomeBackgroundFinalHudEntry = null;
            biomeBackgroundHasFinalHudWaiting = false;
            biomeBackgroundCurrentEntry = null;
            return;
        }
        if (ModConfig.backgroundDisplayConfig.biomeBackground.cooldownEnabled) {
            if (biomeBackgroundIsCooling || biomeBackgroundCurrentEntry != null) {
                return;
            }
        }
        biomeBackgroundFinalHudEntry = new BackgroundDisplayEntry("", true, 0);
        biomeBackgroundHasFinalHudWaiting = true;
    }

    public static void showDimensionBackground(String dimensionId, boolean isDebounceFinal) {
        if (dimensionBackgroundSkipFirstDisplay && !isDebounceFinal) {
            dimensionBackgroundSkipFirstDisplay = false;
            return;
        }
        if (isDebounceFinal) {
            return;
        }
        ModConfig.DimensionBackgroundConfig config = getDimensionBackgroundConfig(dimensionId);
        if (config.cooldownEnabled) {
            if (dimensionBackgroundIsCooling || dimensionBackgroundCurrentEntry != null) {
                return;
            }
        }
        int delayTicks = config.getDisplayDelayInTicks();
        dimensionBackgroundQueue.add(new BackgroundDisplayEntry(dimensionId, false, delayTicks));
    }

    public static void showDimensionBackground(String dimensionId) {
        showDimensionBackground(dimensionId, false);
    }

    public static void showDimensionBackgroundFinalHud(String dimensionId) {
        ModConfig.DimensionBackgroundConfig config = getDimensionBackgroundConfig(dimensionId);
        if (isConstantDisplay(config.fadeInStage, config.stayStage, config.fadeOutStage)) {
            dimensionBackgroundConstantActive = true;
            dimensionBackgroundQueue.clear();
            dimensionBackgroundFinalHudEntry = null;
            dimensionBackgroundHasFinalHudWaiting = false;
            dimensionBackgroundCurrentEntry = null;
            return;
        }
        if (config.cooldownEnabled) {
            if (dimensionBackgroundIsCooling || dimensionBackgroundCurrentEntry != null) {
                return;
            }
        }
        dimensionBackgroundFinalHudEntry = new BackgroundDisplayEntry(dimensionId, true, 0);
        dimensionBackgroundHasFinalHudWaiting = true;
    }

    private static ModConfig.DimensionBackgroundConfig getDimensionBackgroundConfig(String dimensionId) {
        if (DIMENSION_BACKGROUND_CONFIG_CACHE.containsKey(dimensionId)) {
            return DIMENSION_BACKGROUND_CONFIG_CACHE.get(dimensionId);
        }
        
        for (ModConfig.CustomDimensionBackground custom : ModConfig.backgroundDisplayConfig.customDimensionBackgrounds) {
            if (dimensionId.equals(custom.dimensionId)) {
                DIMENSION_BACKGROUND_CONFIG_CACHE.put(dimensionId, custom.config);
                return custom.config;
            }
        }
        
        DIMENSION_BACKGROUND_CONFIG_CACHE.put(dimensionId, ModConfig.backgroundDisplayConfig.defaultDimensionBackground);
        return ModConfig.backgroundDisplayConfig.defaultDimensionBackground;
    }

    private static ModConfig.DimensionSoundConfig getDimensionSoundConfig(String dimensionId) {
        if (DIMENSION_SOUND_CONFIG_CACHE.containsKey(dimensionId)) {
            return DIMENSION_SOUND_CONFIG_CACHE.get(dimensionId);
        }
        
        for (ModConfig.CustomDimensionSound custom : ModConfig.soundDisplayConfig.customDimensionSounds) {
            if (dimensionId.equals(custom.dimensionId)) {
                DIMENSION_SOUND_CONFIG_CACHE.put(dimensionId, custom.config);
                return custom.config;
            }
        }
        
        DIMENSION_SOUND_CONFIG_CACHE.put(dimensionId, ModConfig.soundDisplayConfig.dimensionSound);
        return ModConfig.soundDisplayConfig.dimensionSound;
    }
    
    private static ModConfig.DimensionDisplayConfig getDimensionDisplayConfig(String dimensionId) {
        if (DIMENSION_DISPLAY_CONFIG_CACHE.containsKey(dimensionId)) {
            return DIMENSION_DISPLAY_CONFIG_CACHE.get(dimensionId);
        }
        
        for (ModConfig.DimensionDisplayConfig.CustomDimensionConfig custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
            if (dimensionId.equals(custom.dimensionId)) {
                DIMENSION_DISPLAY_CONFIG_CACHE.put(dimensionId, custom.config);
                return custom.config;
            }
        }
        
        DIMENSION_DISPLAY_CONFIG_CACHE.put(dimensionId, ModConfig.dimensionDisplayConfig);
        return ModConfig.dimensionDisplayConfig;
    }

    public static void playBiomeSound() {
        // 群系常驻显示时一直不播放音效
        if (isBiomeConstant()) {
            return;
        }
        ModConfig.BiomeSoundConfig config = ModConfig.soundDisplayConfig.biomeSound;
        if (config.selectedSound == null || config.selectedSound.isEmpty() || config.selectedSound.equals("无") || config.selectedSound.equals("空")) {
            return;
        }

        if (config.cooldown > 0 && biomeSoundIsCooling) {
            return;
        }

        if (dimensionChangedRecently) {
            return;
        }

        playSound(config.selectedSound, config.volume, config.delay, () -> {
            if (config.cooldown > 0) {
                biomeSoundIsCooling = true;
                biomeSoundCooldownTimer = config.getCooldownInTicks();
            }
        }, SoundKind.BIOME);
    }

    public static void playDimensionSound(String dimensionId) {
        ModConfig.DimensionSoundConfig config = getDimensionSoundConfig(dimensionId);
        if (config.selectedSound == null || config.selectedSound.isEmpty() || config.selectedSound.equals("无") || config.selectedSound.equals("空")) {
            return;
        }

        dimensionChangedRecently = true;
        dimensionChangedTime = System.currentTimeMillis();

        if (config.cooldown > 0 && dimensionSoundIsCooling) {
            return;
        }

        playSound(config.selectedSound, config.volume, config.delay, () -> {
            if (config.cooldown > 0) {
                dimensionSoundIsCooling = true;
                dimensionSoundCooldownTimer = config.getCooldownInTicks();
            }
        }, SoundKind.DIMENSION);
    }

    // 预览音效播放（绕过冷却检查，不影响冷却状态）
    public static void playPreviewSound(boolean isBiome, String dimensionId) {
        if (isBiome) {
            ModConfig.BiomeSoundConfig config = ModConfig.soundDisplayConfig.biomeSound;
            if (config.selectedSound == null || config.selectedSound.isEmpty() || config.selectedSound.equals("无") || config.selectedSound.equals("空")) {
                return;
            }
            playSound(config.selectedSound, config.volume, config.delay, null, SoundKind.PREVIEW);
        } else {
            ModConfig.DimensionSoundConfig config;
            if (dimensionId != null && !dimensionId.isEmpty()) {
                config = getDimensionSoundConfig(dimensionId);
            } else {
                config = ModConfig.soundDisplayConfig.dimensionSound;
            }
            if (config.selectedSound == null || config.selectedSound.isEmpty() || config.selectedSound.equals("无") || config.selectedSound.equals("空")) {
                return;
            }
            playSound(config.selectedSound, config.volume, config.delay, null, SoundKind.PREVIEW);
        }
    }

    /** 退出世界/重置时：立即停止当前音效并清空所有音频状态（不留延迟/解码请求和冷却）。 */
    public static void stopAllCustomSounds() {
        long playing = soundPlayingToken;
        soundActiveToken = 0L;
        if (playing != 0L) {
            stopPlayingSourceImmediately(playing);
        } else {
            soundPlayingToken = 0L;
        }
        biomeSoundCooldownTimer = 0;
        biomeSoundIsCooling = false;
        dimensionSoundCooldownTimer = 0;
        dimensionSoundIsCooling = false;
        dimensionChangedRecently = false;
        dimensionSoundPlayed = false;
    }

    /** 立即停止当前 OpenAL 音源（不淡出）。旧播放线程随后自行清理并退出。 */
    private static void stopPlayingSourceImmediately(long expectedToken) {
        synchronized (SOUND_SOURCE_LOCK) {
            if (soundPlayingToken == expectedToken && soundPlayingSourceId != 0) {
                try {
                    AL10.alSourceStop(soundPlayingSourceId);
                } catch (Exception ignored) {
                }
            }
            if (soundPlayingToken == expectedToken) {
                soundPlayingToken = 0L;
            }
        }
    }

    private static boolean playSound(String soundName, int volume, int delay, Runnable onComplete, SoundKind kind) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return false;
        }

        File soundFile = new File(mc.gameDirectory, "config/better-biome-display/sounds/" + soundName + ".ogg");
        if (!soundFile.exists()
                || !com.example.darksoulsstylepatch.config.ResourceValidator.isLocalSoundUsable(soundFile)) {
            return false;
        }

        // 群系音效：只要当前有音效占用（播放/延迟/解码等待）→ 不打断、不播放、不排队
        if (kind == SoundKind.BIOME && soundActiveToken != 0L) {
            return false;
        }

        float volumeFloat = volume / 100.0f;
        float gameVolume = 1.0f;
        if (mc.options != null) {
            gameVolume = mc.options.getSoundSourceVolume(SoundSource.MASTER);
        }

        long token = SOUND_TOKEN_SEQ.incrementAndGet();
        long delayMs = Math.max(0, delay) * 100L;
        SoundRequest req = new SoundRequest(token, kind, soundFile, volumeFloat, gameVolume, delayMs, onComplete);

        if (kind == SoundKind.BIOME || soundActiveToken == 0L) {
            soundActiveToken = token;
            startSoundRequest(req);
            return true;
        }

        // 打断类（维度/预览）：直接停掉旧音效（不淡出、不等待），立刻启动新音效
        long oldPlaying = soundPlayingToken;
        soundActiveToken = token;
        if (oldPlaying != 0L) {
            stopPlayingSourceImmediately(oldPlaying);
        }
        startSoundRequest(req);
        return true;
    }

    /** 启动一个已确认要播放的请求（有配置延迟则先等待延迟；被取消的延迟请求到期直接作废）。 */
    private static void startSoundRequest(SoundRequest req) {
        if (req.delayMs > 0) {
            new Thread(() -> {
                try {
                    Thread.sleep(req.delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                Minecraft mc = Minecraft.getInstance();
                if (mc != null) {
                    mc.execute(() -> {
                        if (soundActiveToken == req.token && soundPlayingToken == 0L) {
                            beginDecodePlay(req);
                        }
                    });
                }
            }, "BBD Sound Delay").start();
        } else {
            beginDecodePlay(req);
        }
    }

    /** 后台线程解码 OGG，解好后回主线程播放；被更新的音效打断后旧结果自动丢弃。 */
    private static void beginDecodePlay(SoundRequest req) {
        if (soundActiveToken != req.token) return;
        final String cacheKey = req.cacheKey;
        if (FAILED_SOUND_FILES.contains(cacheKey)) {
            if (soundActiveToken == req.token) soundActiveToken = 0L;
            return;
        }
        AudioData cached = cachedSoundData(cacheKey);
        if (cached != null) {
            playPcmData(req, cached);
            return;
        }
        new Thread(() -> {
            AudioData data = null;
            try {
                synchronized (SOUND_DECODE_LOCK) {
                    if (soundActiveToken != req.token) return;
                    data = loadOggAsPcm(req.soundFile, cacheKey);
                }
            } catch (Exception e) {
                System.err.println("[BBD] 后台解码音效失败：" + cacheKey + " -> " + e);
            }
            final AudioData finalData = data;
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(() -> {
                    if (soundActiveToken != req.token) return;
                    if (finalData == null) {
                        FAILED_SOUND_FILES.add(cacheKey);
                        if (soundActiveToken == req.token) soundActiveToken = 0L;
                        return;
                    }
                    SOUND_DATA_CACHE.put(cacheKey, new SoftReference<>(finalData));
                    playPcmData(req, finalData);
                });
            }
        }, "BBD Sound Decode").start();
    }

    /** 从缓存取已解码的音效（软引用可能已被 GC）。 */
    private static AudioData cachedSoundData(String soundName) {
        SoftReference<AudioData> ref = SOUND_DATA_CACHE.get(soundName);
        return ref == null ? null : ref.get();
    }
    
    private static AudioData loadOggAsPcm(File soundFile, String soundName) {
        SoftReference<AudioData> cachedRef = SOUND_DATA_CACHE.get(soundName);
        if (cachedRef != null) {
            AudioData cachedData = cachedRef.get();
            if (cachedData != null) {
                return cachedData;
            }
        }
        
        try (FileInputStream fis = new FileInputStream(soundFile)) {
            byte[] fileData = fis.readAllBytes();
            ByteBuffer oggBuffer = MemoryUtil.memAlloc(fileData.length);
            oggBuffer.put(fileData).flip();
            
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer channels = stack.mallocInt(1);
                IntBuffer sampleRate = stack.mallocInt(1);
                
                ShortBuffer pcmShort = STBVorbis.stb_vorbis_decode_memory(oggBuffer, channels, sampleRate);
                
                if (pcmShort == null) {
                    System.err.println("[BBD] OGG解码失败");
                    MemoryUtil.memFree(oggBuffer);
                    return null;
                }
                
                int channelCount = channels.get(0);
                int sr = sampleRate.get(0);
                int totalSamples = pcmShort.remaining();

                // 解码内存上限：整段 PCM 超过 128MB（≈立体声 12 分钟以上的 CD 音质）直接跳过播放，
                // 防"超长音效"（含被构造的极低码率长音源）把内存吃爆。正常领域音效远达不到。
                if ((long) totalSamples * 2L > 128L * 1024 * 1024) {
                    System.err.println("[BBD] 音效解码数据过大，已跳过播放：" + soundName);
                    MemoryUtil.memFree(oggBuffer);
                    return null;
                }
                
                int pcmSize = totalSamples * 2;
                byte[] pcmData = new byte[pcmSize];
                
                for (int i = 0; i < totalSamples; i++) {
                    short sample = pcmShort.get(i);
                    pcmData[i * 2] = (byte) (sample & 0xFF);
                    pcmData[i * 2 + 1] = (byte) ((sample >> 8) & 0xFF);
                }
                
                MemoryUtil.memFree(oggBuffer);
                AudioData audioData = new AudioData(pcmData, channelCount, sr);
                SOUND_DATA_CACHE.put(soundName, new SoftReference<>(audioData));
                return audioData;
            }
        } catch (Exception e) {
            System.err.println("[BBD] 加载音效文件失败: " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }
    
    private static void playPcmData(SoundRequest req, AudioData audioData) {
        final long myToken = req.token;
        new Thread(() -> {
            try {
                if (soundActiveToken != myToken) return;
                ByteBuffer pcmBuffer = MemoryUtil.memAlloc(audioData.pcmData.length);
                pcmBuffer.put(audioData.pcmData).flip();

                int format;
                if (audioData.channels == 1) {
                    format = AL10.AL_FORMAT_MONO16;
                } else {
                    format = AL10.AL_FORMAT_STEREO16;
                }

                int bufferId = AL10.alGenBuffers();
                AL10.alBufferData(bufferId, format, pcmBuffer, audioData.sampleRate);
                MemoryUtil.memFree(pcmBuffer);

                int sourceId = AL10.alGenSources();
                float baseGain = Math.min(1.0f, req.volume) * req.gameVolume;
                AL10.alSourcei(sourceId, AL10.AL_BUFFER, bufferId);
                AL10.alSourcef(sourceId, AL10.AL_GAIN, baseGain);
                AL10.alSource3f(sourceId, AL10.AL_POSITION, 0.0f, 0.0f, 0.0f);
                AL10.alSourcei(sourceId, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);

                synchronized (SOUND_SOURCE_LOCK) {
                    if (soundActiveToken != myToken) {
                        // 启动前一刻被取消/被更新的音效取代
                        AL10.alDeleteSources(sourceId);
                        AL10.alDeleteBuffers(bufferId);
                        return;
                    }
                    soundPlayingSourceId = sourceId;
                    soundPlayingToken = myToken;
                    AL10.alSourcePlay(sourceId);
                }

                boolean interrupted = false;
                while (true) {
                    if (soundActiveToken != myToken) {
                        interrupted = true;
                        break;
                    }
                    int state = AL10.alGetSourcei(sourceId, AL10.AL_SOURCE_STATE);
                    if (state != AL10.AL_PLAYING) break;
                    Thread.sleep(SOUND_POLL_MS);
                }

                // 直接停止并清理（无淡入淡出）
                synchronized (SOUND_SOURCE_LOCK) {
                    if (soundPlayingSourceId == sourceId) soundPlayingSourceId = 0;
                    if (soundPlayingToken == myToken) soundPlayingToken = 0L;
                    AL10.alSourceStop(sourceId);
                    AL10.alDeleteSources(sourceId);
                    AL10.alDeleteBuffers(bufferId);
                }

                final boolean natural = !interrupted;
                final Runnable cb = req.onComplete;
                Minecraft mc = Minecraft.getInstance();
                if (mc != null) {
                    mc.execute(() -> onSoundPlaybackThreadDone(myToken, natural, cb));
                }
            } catch (Exception e) {
                System.err.println("[BBD] 播放PCM数据失败: " + e.getMessage());
                e.printStackTrace();
                Minecraft mc = Minecraft.getInstance();
                if (mc != null) {
                    mc.execute(() -> onSoundPlaybackThreadDone(myToken, false, null));
                }
            }
        }, "BBD Sound Player").start();
    }

    /** 播放线程结束后的主线程收尾：自然播完才触发冷却回调；被打断/退出世界不触发。 */
    private static void onSoundPlaybackThreadDone(long token, boolean natural, Runnable onComplete) {
        if (natural && soundActiveToken == token) {
            soundActiveToken = 0L;
            if (onComplete != null) {
                try {
                    onComplete.run();
                } catch (Exception e) {
                    System.err.println("[BBD] 音效完成回调异常：" + e.getMessage());
                }
            }
        } else if (!natural && soundActiveToken == token) {
            // 异常/失败退出且没有新请求接管：释放槽位，避免一直卡住"正在播放"
            soundActiveToken = 0L;
        }
    }

    // 兼容原有show方法
    public static void show(Component text, boolean isDebounceFinal) {
        showBiome(text, isDebounceFinal);
    }

    public static void show(Component text) {
        showBiome(text);
    }

    public static void showFinalHud(Component text) {
        showBiomeFinalHud(text);
    }

    // 设置防抖完成回调（兼容原有代码）
    public static void setDebounceFinalHudCompleteCallback(Runnable callback) {
        debounceFinalHudCompleteCallback = callback;
    }

    // 同步所有模块的配置值
    private static void updateAllConfigValues() {
        // 群系
        ModConfig.BiomeDisplayConfig biomeConfig = ModConfig.biomeDisplayConfig;
        biomeFadeIn = Math.max(2, biomeConfig.getStageTimeInTicks(biomeConfig.fadeInStage));
        biomeStay = Math.max(2, biomeConfig.getStageTimeInTicks(biomeConfig.stayStage));
        biomeFadeOut = Math.max(2, biomeConfig.getStageTimeInTicks(biomeConfig.fadeOutStage));
        biomeTotal = biomeFadeIn + biomeStay + biomeFadeOut;
        biomeFadeInMs = biomeFadeIn * 50L;
        biomeStayMs = biomeStay * 50L;
        biomeFadeOutMs = biomeFadeOut * 50L;
        biomeTotalMs = biomeTotal * 50L;

        // 维度
        ModConfig.DimensionDisplayConfig dimConfig = ModConfig.dimensionDisplayConfig;
        dimensionFadeIn = Math.max(2, dimConfig.getStageTimeInTicks(dimConfig.fadeInStage));
        dimensionStay = Math.max(2, dimConfig.getStageTimeInTicks(dimConfig.stayStage));
        dimensionFadeOut = Math.max(2, dimConfig.getStageTimeInTicks(dimConfig.fadeOutStage));
        dimensionTotal = dimensionFadeIn + dimensionStay + dimensionFadeOut;
        dimensionFadeInMs = dimensionFadeIn * 50L;
        dimensionStayMs = dimensionStay * 50L;
        dimensionFadeOutMs = dimensionFadeOut * 50L;
        dimensionTotalMs = dimensionTotal * 50L;

        // 群系背景
        ModConfig.BiomeBackgroundConfig biomeBgConfig = ModConfig.backgroundDisplayConfig.biomeBackground;
        biomeBackgroundFadeIn = Math.max(2, biomeBgConfig.getStageTimeInTicks(biomeBgConfig.fadeInStage));
        biomeBackgroundStay = Math.max(2, biomeBgConfig.getStageTimeInTicks(biomeBgConfig.stayStage));
        biomeBackgroundFadeOut = Math.max(2, biomeBgConfig.getStageTimeInTicks(biomeBgConfig.fadeOutStage));
        biomeBackgroundTotal = biomeBackgroundFadeIn + biomeBackgroundStay + biomeBackgroundFadeOut;
        biomeBackgroundFadeInMs = biomeBackgroundFadeIn * 50L;
        biomeBackgroundStayMs = biomeBackgroundStay * 50L;
        biomeBackgroundFadeOutMs = biomeBackgroundFadeOut * 50L;
        biomeBackgroundTotalMs = biomeBackgroundTotal * 50L;

        // 维度背景
        ModConfig.DimensionBackgroundConfig dimBgConfig = ModConfig.backgroundDisplayConfig.defaultDimensionBackground;
        dimensionBackgroundFadeIn = Math.max(2, dimBgConfig.getStageTimeInTicks(dimBgConfig.fadeInStage));
        dimensionBackgroundStay = Math.max(2, dimBgConfig.getStageTimeInTicks(dimBgConfig.stayStage));
        dimensionBackgroundFadeOut = Math.max(2, dimBgConfig.getStageTimeInTicks(dimBgConfig.fadeOutStage));
        dimensionBackgroundTotal = dimensionBackgroundFadeIn + dimensionBackgroundStay + dimensionBackgroundFadeOut;
        dimensionBackgroundFadeInMs = dimensionBackgroundFadeIn * 50L;
        dimensionBackgroundStayMs = dimensionBackgroundStay * 50L;
        dimensionBackgroundFadeOutMs = dimensionBackgroundFadeOut * 50L;
        dimensionBackgroundTotalMs = dimensionBackgroundTotal * 50L;
    }

    // ========== 常驻显示判断（三阶段不透明度全100% → 常驻显示不播动画） ==========
    private static boolean isConstantDisplay(ModConfig.Stage fadeIn, ModConfig.Stage stay, ModConfig.Stage fadeOut) {
        return fadeIn.opacity >= 100 && stay.opacity >= 100 && fadeOut.opacity >= 100;
    }

    // 群系文字常驻
    public static boolean isBiomeTextConstant() {
        ModConfig.BiomeDisplayConfig c = ModConfig.biomeDisplayConfig;
        return isConstantDisplay(c.fadeInStage, c.stayStage, c.fadeOutStage);
    }

    // 当前维度文字常驻
    public static boolean isDimensionTextConstant() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return false;
        ModConfig.DimensionDisplayConfig c = getDimensionDisplayConfig(mc.level.dimension().location().toString());
        return isConstantDisplay(c.fadeInStage, c.stayStage, c.fadeOutStage);
    }

    // 群系背景常驻
    public static boolean isBiomeBackgroundConstant() {
        ModConfig.BiomeBackgroundConfig c = ModConfig.backgroundDisplayConfig.biomeBackground;
        return isConstantDisplay(c.fadeInStage, c.stayStage, c.fadeOutStage);
    }

    // 当前维度背景常驻
    public static boolean isDimensionBackgroundConstant() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return false;
        ModConfig.DimensionBackgroundConfig c = getDimensionBackgroundConfig(mc.level.dimension().location().toString());
        return isConstantDisplay(c.fadeInStage, c.stayStage, c.fadeOutStage);
    }

    // 群系模块整体常驻（文字或背景任一常驻）
    private static boolean isBiomeConstant() {
        return isBiomeTextConstant() || isBiomeBackgroundConstant();
    }

    // 重置所有模块的冷却状态
    public static void resetAllCooldownState() {
        // 清空队列
        biomeQueue.clear();
        dimensionQueue.clear();
        biomeBackgroundQueue.clear();
        dimensionBackgroundQueue.clear();
        
        // 清空当前播放条目
        biomeCurrentEntry = null;
        dimensionCurrentEntry = null;
        biomeBackgroundCurrentEntry = null;
        dimensionBackgroundCurrentEntry = null;
        
        // 重置计时器
        biomeTimer = 0;
        dimensionTimer = 0;
        biomeBackgroundTimer = 0;
        dimensionBackgroundTimer = 0;
        
        // 重置显示开始时间
        biomeDisplayStartTime = 0;
        dimensionDisplayStartTime = 0;
        biomeBackgroundDisplayStartTime = 0;
        dimensionBackgroundDisplayStartTime = 0;
        
        // 清空final hud等待状态
        biomeHasFinalHudWaiting = false;
        biomeFinalHudEntry = null;
        dimensionHasFinalHudWaiting = false;
        dimensionFinalHudEntry = null;
        biomeBackgroundHasFinalHudWaiting = false;
        biomeBackgroundFinalHudEntry = null;
        dimensionBackgroundHasFinalHudWaiting = false;
        dimensionBackgroundFinalHudEntry = null;
        
        // 群系
        biomeCooldownTimer = 0;
        biomeIsCooling = false;
        biomePendingCooledEntry = null;
        // 维度
        dimensionCooldownTimer = 0;
        dimensionIsCooling = false;
        dimensionPendingCooledEntry = null;
        // 群系背景
        biomeBackgroundCooldownTimer = 0;
        biomeBackgroundIsCooling = false;
        biomeBackgroundPendingCooledEntry = null;
        // 维度背景
        dimensionBackgroundCooldownTimer = 0;
        dimensionBackgroundIsCooling = false;
        dimensionBackgroundPendingCooledEntry = null;
        // 群系音效
        biomeSoundCooldownTimer = 0;
        biomeSoundIsCooling = false;
        // 维度音效
        dimensionSoundCooldownTimer = 0;
        dimensionSoundIsCooling = false;
        dimensionChangedRecently = false;
        dimensionSoundPlayed = false;

        // 常驻显示状态
        biomeConstantText = null;
        dimensionConstantText = null;
        biomeBackgroundConstantActive = false;
        dimensionBackgroundConstantActive = false;
    }

    // 兼容原有方法
    public static void resetCooldownState() {
        resetAllCooldownState();
    }

    // ========== 切换维度清零机制：重置所有模块的显示状态 ==========
    public static void resetAllDisplayOnDimensionSwitch() {
        resetAllCooldownState();
        
        // 切换维度后所有模块立刻显示，不跳过首次
        dimensionSkipFirstDisplay = false;
        biomeSkipFirstDisplay = false;
        dimensionBackgroundSkipFirstDisplay = false;
        biomeBackgroundSkipFirstDisplay = false;
    }

    // 全局状态重置（退出世界时调用）
    public static void resetAllState() {
        // 退出世界时强制停止可能遗留的预览状态（如预览中途退出世界），避免下次进世界不渲染 HUD
        isPreviewingAnimation = false;
        previewStartTime = 0;
        previewLastTimeNanos = 0;
        previewAccumulatedProgress = 0.0f;
        previewAnimationEndCallback = null;

        // 群系
        biomeCurrentEntry = null;
        biomeQueue.clear();
        biomeHasFinalHudWaiting = false;
        biomeFinalHudEntry = null;
        biomeTimer = 0;
        biomeDisplayStartTime = 0;
        biomeCooldownTimer = 0;
        biomeIsCooling = false;
        biomePendingCooledEntry = null;
        biomeSkipFirstDisplay = true;

        // 维度
        dimensionCurrentEntry = null;
        dimensionQueue.clear();
        dimensionHasFinalHudWaiting = false;
        dimensionFinalHudEntry = null;
        dimensionTimer = 0;
        dimensionDisplayStartTime = 0;
        dimensionCooldownTimer = 0;
        dimensionIsCooling = false;
        dimensionPendingCooledEntry = null;
        dimensionSkipFirstDisplay = true;

        // 群系背景
        biomeBackgroundCurrentEntry = null;
        biomeBackgroundQueue.clear();
        biomeBackgroundHasFinalHudWaiting = false;
        biomeBackgroundFinalHudEntry = null;
        biomeBackgroundTimer = 0;
        biomeBackgroundDisplayStartTime = 0;
        biomeBackgroundCooldownTimer = 0;
        biomeBackgroundIsCooling = false;
        biomeBackgroundPendingCooledEntry = null;
        biomeBackgroundSkipFirstDisplay = true;

        // 维度背景
        dimensionBackgroundCurrentEntry = null;
        dimensionBackgroundQueue.clear();
        dimensionBackgroundHasFinalHudWaiting = false;
        dimensionBackgroundFinalHudEntry = null;
        dimensionBackgroundTimer = 0;
        dimensionBackgroundDisplayStartTime = 0;
        dimensionBackgroundCooldownTimer = 0;
        dimensionBackgroundIsCooling = false;
        dimensionBackgroundPendingCooledEntry = null;
        dimensionBackgroundSkipFirstDisplay = true;

        // 常驻显示状态
        biomeConstantText = null;
        dimensionConstantText = null;
        biomeBackgroundConstantActive = false;
        dimensionBackgroundConstantActive = false;

        // 通用
        isInSettingsScreen = false;
        retireAllFontRenderers();
        clearBackgroundTextureCache();
        FAILED_BACKGROUND_IMAGES.clear();
        DIMENSION_BACKGROUND_CONFIG_CACHE.clear();
        DIMENSION_DISPLAY_CONFIG_CACHE.clear();
        currentLoadedFont = "默认";
        currentLoadedResolution = 4;
        currentLoadedOutlineThickness = 0;
        customFontRenderer = null;
        lazyLoadAttempted = false;
        deltaMethod = null;
        isFloatDelta = false;
        configValuesNeedUpdate = true;

        // 退出世界：立刻停止并清空所有音效状态
        stopAllCustomSounds();
    }

    // 打开设置界面时重置状态（不清空缓存）
    public static void resetAllStateForSettingsScreen() {
        // 群系
        biomeCurrentEntry = null;
        biomeQueue.clear();
        biomeHasFinalHudWaiting = false;
        biomeFinalHudEntry = null;
        biomeTimer = 0;
        biomeDisplayStartTime = 0;
        biomeCooldownTimer = 0;
        biomeIsCooling = false;
        biomePendingCooledEntry = null;

        // 维度
        dimensionCurrentEntry = null;
        dimensionQueue.clear();
        dimensionHasFinalHudWaiting = false;
        dimensionFinalHudEntry = null;
        dimensionTimer = 0;
        dimensionDisplayStartTime = 0;
        dimensionCooldownTimer = 0;
        dimensionIsCooling = false;
        dimensionPendingCooledEntry = null;

        // 群系背景
        biomeBackgroundCurrentEntry = null;
        biomeBackgroundQueue.clear();
        biomeBackgroundHasFinalHudWaiting = false;
        biomeBackgroundFinalHudEntry = null;
        biomeBackgroundTimer = 0;
        biomeBackgroundDisplayStartTime = 0;
        biomeBackgroundCooldownTimer = 0;
        biomeBackgroundIsCooling = false;
        biomeBackgroundPendingCooledEntry = null;

        // 维度背景
        dimensionBackgroundCurrentEntry = null;
        dimensionBackgroundQueue.clear();
        dimensionBackgroundHasFinalHudWaiting = false;
        dimensionBackgroundFinalHudEntry = null;
        dimensionBackgroundTimer = 0;
        dimensionBackgroundDisplayStartTime = 0;
        dimensionBackgroundCooldownTimer = 0;
        dimensionBackgroundIsCooling = false;
        dimensionBackgroundPendingCooledEntry = null;

        // 常驻显示状态
        biomeConstantText = null;
        dimensionConstantText = null;
        biomeBackgroundConstantActive = false;
        dimensionBackgroundConstantActive = false;
    }

    // ========== 核心渲染逻辑（四个模块按层级渲染） ==========
    private static void render(GuiGraphics context, float delta) {
        if (isInSettingsScreen) {
            return;
        }

        if (ModConfig.hideHudOnF1 && Minecraft.getInstance().options.hideGui) {
            return;
        }

        int screenCenterX = cachedScreenCenterX;
        int screenCenterY = cachedScreenCenterY;

        if (screenCenterX == 0 || screenCenterY == 0) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.getWindow() != null) {
                screenCenterX = mc.getWindow().getGuiScaledWidth() / 2;
                screenCenterY = mc.getWindow().getGuiScaledHeight() / 2;
                cachedScreenCenterX = screenCenterX;
                cachedScreenCenterY = screenCenterY;
            } else {
                return;
            }
        }

        // ========== 1. 先渲染维度背景（最下层） ==========
        renderBackgroundLayer(context, screenCenterX, screenCenterY, true);

        // ========== 2. 再渲染维度文字HUD（下层） ==========
        if (isDimensionTextConstant()) {
            dimensionQueue.clear();
            dimensionFinalHudEntry = null;
            dimensionHasFinalHudWaiting = false;
            dimensionCurrentEntry = null;
            if (dimensionConstantText != null) {
                Minecraft mc = Minecraft.getInstance();
                String currentDimensionId = mc.level != null ? mc.level.dimension().location().toString() : "";
                renderRealModuleHUD(
                        context, screenCenterX, screenCenterY,
                        dimensionConstantText, false,
                        0,
                        dimensionFadeInMs, dimensionStayMs, dimensionFadeOutMs, dimensionTotalMs,
                        getDimensionDisplayConfig(currentDimensionId)
                );
            }
        } else if (dimensionCurrentEntry == null) {
            if (!dimensionQueue.isEmpty()) {
                dimensionCurrentEntry = dimensionQueue.poll();
                dimensionTimer = -dimensionCurrentEntry.delayTicks;
                dimensionDisplayStartTime = System.currentTimeMillis();
            } else if (dimensionHasFinalHudWaiting) {
                dimensionCurrentEntry = dimensionFinalHudEntry;
                dimensionFinalHudEntry = null;
                dimensionHasFinalHudWaiting = false;
                dimensionTimer = 0;
                dimensionDisplayStartTime = System.currentTimeMillis();
            }
        }

        if (dimensionCurrentEntry != null) {
            long currentTime = System.currentTimeMillis();
            long elapsedMs = currentTime - dimensionDisplayStartTime;
            long effectiveTimeMs = elapsedMs - dimensionCurrentEntry.delayMs;

            if (effectiveTimeMs >= 0) {
                if (!dimensionSoundPlayed) {
                    dimensionSoundPlayed = true;
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.level != null) {
                        playDimensionSound(mc.level.dimension().location().toString());
                    }
                }

                Minecraft mc = Minecraft.getInstance();
                String currentDimensionId = mc.level != null ? mc.level.dimension().location().toString() : "";
                ModConfig.DimensionDisplayConfig currentDimConfig = getDimensionDisplayConfig(currentDimensionId);
                
                long dimFadeInMs = Math.max(2, currentDimConfig.getStageTimeInTicks(currentDimConfig.fadeInStage)) * 50L;
                long dimStayMs = Math.max(2, currentDimConfig.getStageTimeInTicks(currentDimConfig.stayStage)) * 50L;
                long dimFadeOutMs = Math.max(2, currentDimConfig.getStageTimeInTicks(currentDimConfig.fadeOutStage)) * 50L;
                long dimTotalMs = dimFadeInMs + dimStayMs + dimFadeOutMs;
                
                boolean finished = renderRealModuleHUD(
                        context, screenCenterX, screenCenterY,
                        dimensionCurrentEntry.text, dimensionCurrentEntry.isDebounceFinal,
                        effectiveTimeMs,
                        dimFadeInMs, dimStayMs, dimFadeOutMs, dimTotalMs,
                        currentDimConfig
                );

                if (finished || dimensionTimer >= dimensionTotal) {
                    if (dimensionCurrentEntry.isDebounceFinal && debounceFinalHudCompleteCallback != null) {
                        debounceFinalHudCompleteCallback.run();
                    }
                    dimensionCurrentEntry = null;
                    dimensionTimer = 0;
                    dimensionDisplayStartTime = 0;
                    dimensionSoundPlayed = false;
                }
            }
        }

        // ========== 3. 再渲染群系背景（上层） ==========
        renderBackgroundLayer(context, screenCenterX, screenCenterY, false);

        // ========== 4. 最后渲染群系文字HUD（最上层） ==========
        if (isBiomeTextConstant()) {
            biomeQueue.clear();
            biomeFinalHudEntry = null;
            biomeHasFinalHudWaiting = false;
            biomeCurrentEntry = null;
            if (biomeConstantText != null) {
                renderRealModuleHUD(
                        context, screenCenterX, screenCenterY,
                        biomeConstantText, false,
                        0,
                        biomeFadeInMs, biomeStayMs, biomeFadeOutMs, biomeTotalMs,
                        ModConfig.biomeDisplayConfig
                );
            }
        } else if (biomeCurrentEntry == null) {
            if (!biomeQueue.isEmpty()) {
                biomeCurrentEntry = biomeQueue.poll();
                biomeTimer = -biomeCurrentEntry.delayTicks;
                biomeDisplayStartTime = System.currentTimeMillis();
                playBiomeSound();
            } else if (biomeHasFinalHudWaiting) {
                biomeCurrentEntry = biomeFinalHudEntry;
                biomeFinalHudEntry = null;
                biomeHasFinalHudWaiting = false;
                biomeTimer = 0;
                biomeDisplayStartTime = System.currentTimeMillis();
                playBiomeSound();
            }
        }

        if (biomeCurrentEntry != null) {
            long currentTime = System.currentTimeMillis();
            long elapsedMs = currentTime - biomeDisplayStartTime;
            long effectiveTimeMs = elapsedMs - biomeCurrentEntry.delayMs;

            if (effectiveTimeMs >= 0) {
                boolean finished = renderRealModuleHUD(
                        context, screenCenterX, screenCenterY,
                        biomeCurrentEntry.text, biomeCurrentEntry.isDebounceFinal,
                        effectiveTimeMs,
                        biomeFadeInMs, biomeStayMs, biomeFadeOutMs, biomeTotalMs,
                        ModConfig.biomeDisplayConfig
                );

                if (finished || biomeTimer >= biomeTotal) {
                    if (biomeCurrentEntry.isDebounceFinal && debounceFinalHudCompleteCallback != null) {
                        debounceFinalHudCompleteCallback.run();
                    }
                    biomeCurrentEntry = null;
                    biomeTimer = 0;
                    biomeDisplayStartTime = 0;
                    if (ModConfig.biomeDisplayConfig.cooldownEnabled) {
                        biomeIsCooling = true;
                        biomeCooldownTimer = ModConfig.biomeDisplayConfig.getCooldownInTicks();
                    }
                }
            }
        }
    }

    private static void renderBackgroundLayer(GuiGraphics context, int screenCenterX, int screenCenterY, boolean isDimension) {
        if (isDimension) {
            if (isDimensionBackgroundConstant()) {
                dimensionBackgroundConstantActive = true; // 常显配置存在即自动激活，设置界面重置后也能立即恢复
                dimensionBackgroundQueue.clear();
                dimensionBackgroundFinalHudEntry = null;
                dimensionBackgroundHasFinalHudWaiting = false;
                dimensionBackgroundCurrentEntry = null;
                if (dimensionBackgroundConstantActive) {
                    Minecraft mc = Minecraft.getInstance();
                    String dimId = mc.level != null ? mc.level.dimension().location().toString() : "";
                    ModConfig.DimensionBackgroundConfig config = getDimensionBackgroundConfig(dimId);
                    long fadeInMs = Math.max(2, config.getStageTimeInTicks(config.fadeInStage)) * 50L;
                    long stayMs = Math.max(2, config.getStageTimeInTicks(config.stayStage)) * 50L;
                    long fadeOutMs = Math.max(2, config.getStageTimeInTicks(config.fadeOutStage)) * 50L;
                    long totalMs = fadeInMs + stayMs + fadeOutMs;
                    renderRealBackgroundHUD(context, screenCenterX, screenCenterY, config, 0, fadeInMs, stayMs, fadeOutMs, totalMs);
                }
                return;
            }
            if (dimensionBackgroundCurrentEntry == null) {
                if (!dimensionBackgroundQueue.isEmpty()) {
                    dimensionBackgroundCurrentEntry = dimensionBackgroundQueue.poll();
                    dimensionBackgroundTimer = -dimensionBackgroundCurrentEntry.delayTicks;
                    dimensionBackgroundDisplayStartTime = System.currentTimeMillis();
                    dimensionBackgroundCurrentEntry.startTimeNanos = System.nanoTime();
                    dimensionBackgroundCurrentEntry.accumulatedProgress = 0.0f;
                } else if (dimensionBackgroundHasFinalHudWaiting) {
                    dimensionBackgroundCurrentEntry = dimensionBackgroundFinalHudEntry;
                    dimensionBackgroundFinalHudEntry = null;
                    dimensionBackgroundHasFinalHudWaiting = false;
                    dimensionBackgroundTimer = 0;
                    dimensionBackgroundDisplayStartTime = System.currentTimeMillis();
                    dimensionBackgroundCurrentEntry.startTimeNanos = System.nanoTime();
                    dimensionBackgroundCurrentEntry.accumulatedProgress = 0.0f;
                }
            }

            if (dimensionBackgroundCurrentEntry != null) {
                String dimensionId = dimensionBackgroundCurrentEntry.dimensionId;
                ModConfig.DimensionBackgroundConfig config = getDimensionBackgroundConfig(dimensionId);
                
                long fadeInMs = Math.max(2, config.getStageTimeInTicks(config.fadeInStage)) * 50L;
                long stayMs = Math.max(2, config.getStageTimeInTicks(config.stayStage)) * 50L;
                long fadeOutMs = Math.max(2, config.getStageTimeInTicks(config.fadeOutStage)) * 50L;
                long totalMs = fadeInMs + stayMs + fadeOutMs;
                
                long currentTime = System.currentTimeMillis();
                long elapsedMs = currentTime - dimensionBackgroundDisplayStartTime;
                long effectiveTimeMs = elapsedMs - dimensionBackgroundCurrentEntry.delayMs;

                if (effectiveTimeMs >= 0) {
                    // 直接用真实经过时间（与字体 HUD、预览动画同一套时钟）：原来的进度平滑会丢掉卡顿帧的进度且补不回来，导致和字体错位
                    boolean finished = renderRealBackgroundHUD(
                            context, screenCenterX, screenCenterY,
                            config,
                            effectiveTimeMs,
                            fadeInMs, stayMs, fadeOutMs, totalMs
                    );

                    if (finished || dimensionBackgroundTimer >= (totalMs / 50L)) {
                        String dimId = dimensionBackgroundCurrentEntry != null ? dimensionBackgroundCurrentEntry.dimensionId : "";
                        dimensionBackgroundCurrentEntry = null;
                        dimensionBackgroundTimer = 0;
                        dimensionBackgroundDisplayStartTime = 0;
                        ModConfig.DimensionBackgroundConfig dimBgConfig = getDimensionBackgroundConfig(dimId);
                        if (dimBgConfig.cooldownEnabled) {
                            dimensionBackgroundIsCooling = true;
                            dimensionBackgroundCooldownTimer = dimBgConfig.getCooldownInTicks();
                        }
                    }
                }
            }
        } else {
            if (isBiomeBackgroundConstant()) {
                biomeBackgroundConstantActive = true; // 常显配置存在即自动激活，设置界面重置后也能立即恢复
                biomeBackgroundQueue.clear();
                biomeBackgroundFinalHudEntry = null;
                biomeBackgroundHasFinalHudWaiting = false;
                biomeBackgroundCurrentEntry = null;
                if (biomeBackgroundConstantActive) {
                    ModConfig.BiomeBackgroundConfig config = ModConfig.backgroundDisplayConfig.biomeBackground;
                    long fadeInMs = Math.max(2, config.getStageTimeInTicks(config.fadeInStage)) * 50L;
                    long stayMs = Math.max(2, config.getStageTimeInTicks(config.stayStage)) * 50L;
                    long fadeOutMs = Math.max(2, config.getStageTimeInTicks(config.fadeOutStage)) * 50L;
                    long totalMs = fadeInMs + stayMs + fadeOutMs;
                    renderRealBackgroundHUD(context, screenCenterX, screenCenterY, config, 0, fadeInMs, stayMs, fadeOutMs, totalMs);
                }
                return;
            }
            if (biomeBackgroundCurrentEntry == null) {
                if (!biomeBackgroundQueue.isEmpty()) {
                    biomeBackgroundCurrentEntry = biomeBackgroundQueue.poll();
                    biomeBackgroundTimer = -biomeBackgroundCurrentEntry.delayTicks;
                    biomeBackgroundDisplayStartTime = System.currentTimeMillis();
                    biomeBackgroundCurrentEntry.startTimeNanos = System.nanoTime();
                    biomeBackgroundCurrentEntry.accumulatedProgress = 0.0f;
                } else if (biomeBackgroundHasFinalHudWaiting) {
                    biomeBackgroundCurrentEntry = biomeBackgroundFinalHudEntry;
                    biomeBackgroundFinalHudEntry = null;
                    biomeBackgroundHasFinalHudWaiting = false;
                    biomeBackgroundTimer = 0;
                    biomeBackgroundDisplayStartTime = System.currentTimeMillis();
                    biomeBackgroundCurrentEntry.startTimeNanos = System.nanoTime();
                    biomeBackgroundCurrentEntry.accumulatedProgress = 0.0f;
                }
            }

            if (biomeBackgroundCurrentEntry != null) {
                long currentTime = System.currentTimeMillis();
                long elapsedMs = currentTime - biomeBackgroundDisplayStartTime;
                long effectiveTimeMs = elapsedMs - biomeBackgroundCurrentEntry.delayMs;

                if (effectiveTimeMs >= 0) {
                    ModConfig.BiomeBackgroundConfig config = ModConfig.backgroundDisplayConfig.biomeBackground;
                    
                    // 直接从配置读取三阶段时间，避免使用缓存导致修改不生效
                    long fadeInMs = Math.max(2, config.getStageTimeInTicks(config.fadeInStage)) * 50L;
                    long stayMs = Math.max(2, config.getStageTimeInTicks(config.stayStage)) * 50L;
                    long fadeOutMs = Math.max(2, config.getStageTimeInTicks(config.fadeOutStage)) * 50L;
                    long totalMs = fadeInMs + stayMs + fadeOutMs;
                    
                    // 直接用真实经过时间（与字体 HUD、预览动画同一套时钟）：原来的进度平滑会丢掉卡顿帧的进度且补不回来，导致和字体错位
                    boolean finished = renderRealBackgroundHUD(
                            context, screenCenterX, screenCenterY,
                            config,
                            effectiveTimeMs,
                            fadeInMs, stayMs, fadeOutMs, totalMs
                    );

                    if (finished || biomeBackgroundTimer >= (totalMs / 50L)) {
                        biomeBackgroundCurrentEntry = null;
                        biomeBackgroundTimer = 0;
                        biomeBackgroundDisplayStartTime = 0;
                        if (ModConfig.backgroundDisplayConfig.biomeBackground.cooldownEnabled) {
                            biomeBackgroundIsCooling = true;
                            biomeBackgroundCooldownTimer = ModConfig.backgroundDisplayConfig.biomeBackground.getCooldownInTicks();
                        }
                    }
                }
            }
        }
    }
    
    private static float calculateSmoothedProgress(BackgroundDisplayEntry entry, long effectiveTimeMs, long totalMs) {
        long nowNanos = System.nanoTime();
        long deltaNanos = nowNanos - entry.startTimeNanos;
        entry.startTimeNanos = nowNanos;
        
        float targetProgress = (float) effectiveTimeMs / totalMs;
        float deltaProgress = (float) deltaNanos / (totalMs * 1_000_000.0f);
        
        float maxDeltaPerFrame = 0.03f;
        deltaProgress = Math.max(-maxDeltaPerFrame, Math.min(maxDeltaPerFrame, deltaProgress));
        
        entry.accumulatedProgress += deltaProgress;
        entry.accumulatedProgress = Math.max(0.0f, Math.min(1.0f, entry.accumulatedProgress));
        
        float alpha = 0.15f;
        float smoothedProgress = entry.accumulatedProgress * (1 - alpha) + targetProgress * alpha;
        
        return Math.max(0.0f, Math.min(1.0f, smoothedProgress));
    }
    
    private static long previewLastTimeNanos = 0;
    private static float previewAccumulatedProgress = 0.0f;
    
    private static float calculatePreviewSmoothedProgress(long elapsedMs, long totalMs) {
        long nowNanos = System.nanoTime();
        long deltaNanos = previewLastTimeNanos == 0 ? 0 : nowNanos - previewLastTimeNanos;
        previewLastTimeNanos = nowNanos;
        
        float targetProgress = (float) elapsedMs / totalMs;
        float deltaProgress = (float) deltaNanos / (totalMs * 1_000_000.0f);
        
        float maxDeltaPerFrame = 0.03f;
        deltaProgress = Math.max(-maxDeltaPerFrame, Math.min(maxDeltaPerFrame, deltaProgress));
        
        previewAccumulatedProgress += deltaProgress;
        previewAccumulatedProgress = Math.max(0.0f, Math.min(1.0f, previewAccumulatedProgress));
        
        float alpha = 0.15f;
        float smoothedProgress = previewAccumulatedProgress * (1 - alpha) + targetProgress * alpha;
        
        return Math.max(0.0f, Math.min(1.0f, smoothedProgress));
    }

    // ========== 背景渲染方法（优化版：浮点插值 + 缓动函数） ==========
    public static boolean renderRealBackgroundHUD(GuiGraphics context, int screenCenterX, int screenCenterY,
                                                    Object configObj, long elapsedMs,
                                                    long fadeInMs, long stayMs, long fadeOutMs, long totalMs) {
        try {
            return renderRealBackgroundHUDInternal(context, screenCenterX, screenCenterY,
                    configObj, elapsedMs, fadeInMs, stayMs, fadeOutMs, totalMs);
        } catch (Exception e) {
            System.err.println("[BBD] 背景HUD渲染异常: " + e.getMessage());
            e.printStackTrace();
            return true;
        }
    }
    
    private static boolean renderRealBackgroundHUDInternal(GuiGraphics context, int screenCenterX, int screenCenterY,
                                                    Object configObj, long elapsedMs,
                                                    long fadeInMs, long stayMs, long fadeOutMs, long totalMs) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            if (!isPreviewingAnimation) return true;
        }

        int baseX, baseY;
        String selectedImage;
        ModConfig.Stage fadeInStage, stayStage, fadeOutStage;

        if (configObj instanceof ModConfig.BiomeBackgroundConfig) {
            ModConfig.BiomeBackgroundConfig config = (ModConfig.BiomeBackgroundConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            fadeInStage = config.fadeInStage;
            stayStage = config.stayStage;
            fadeOutStage = config.fadeOutStage;
        } else {
            ModConfig.DimensionBackgroundConfig config = (ModConfig.DimensionBackgroundConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            fadeInStage = config.fadeInStage;
            stayStage = config.stayStage;
            fadeOutStage = config.fadeOutStage;
        }

        if ("空".equals(selectedImage) || selectedImage == null || selectedImage.isEmpty()) {
            return false;
        }

        float alpha;
        boolean isFinished = false;

        boolean constantMode = isConstantDisplay(fadeInStage, stayStage, fadeOutStage);

        ModConfig.Stage fromStage = null;
        ModConfig.Stage toStage = null;
        float progress = 0.0f;

        if (!constantMode) {
            if (elapsedMs <= fadeInMs) {
                progress = (float) elapsedMs / fadeInMs;
                progress = easeCubicInOut(progress);
                fromStage = fadeInStage;
                toStage = stayStage;
            } else if (elapsedMs <= fadeInMs + stayMs) {
                fromStage = stayStage;
                toStage = stayStage;
                progress = 1.0f;
            } else if (elapsedMs <= totalMs) {
                progress = (float) (elapsedMs - fadeInMs - stayMs) / fadeOutMs;
                progress = easeCubicInOut(progress);
                fromStage = stayStage;
                toStage = fadeOutStage;
            } else {
                alpha = 0;
                isFinished = true;
                return isFinished;
            }
        }

        FloatStage currentStage;
        if (constantMode) {
            currentStage = interpolateFloatStage(stayStage, stayStage, 1.0f);
        } else {
            currentStage = interpolateFloatStage(fromStage, toStage, progress);
        }

        float renderX = (float) screenCenterX + baseX + currentStage.x;
        float renderY = (float) screenCenterY + baseY + currentStage.y;

        float scaleX = Math.max(0.01f, currentStage.scaleX / 100.0f);
        float scaleY = Math.max(0.01f, currentStage.scaleY / 100.0f);

        alpha = currentStage.opacity / 100.0f;

        ResourceLocation textureId = getBackgroundTexture(selectedImage);
        if (textureId == null) {
            return false;
        }

        int imageWidth, imageHeight;
        int[] cachedSize = BACKGROUND_IMAGE_SIZE_CACHE.get(selectedImage);
        if (cachedSize != null) {
            imageWidth = cachedSize[0];
            imageHeight = cachedSize[1];
        } else {
            try {
                var textureManager = mc.getTextureManager();
                var texture = textureManager.getTexture(textureId);
                if (texture instanceof net.minecraft.client.renderer.texture.DynamicTexture) {
                    com.mojang.blaze3d.platform.NativeImage image = ((net.minecraft.client.renderer.texture.DynamicTexture) texture).getPixels();
                    if (image != null) {
                        imageWidth = image.getWidth();
                        imageHeight = image.getHeight();
                        BACKGROUND_IMAGE_SIZE_CACHE.put(selectedImage, new int[]{imageWidth, imageHeight});
                    } else {
                        return false;
                    }
                } else {
                    return false;
                }
            } catch (Exception e) {
                return false;
            }
        }

        float drawLeft = (float) screenCenterX + baseX - imageWidth / 2.0f + currentStage.x;
        float drawTop = (float) screenCenterY + baseY - imageHeight / 2.0f + currentStage.y;

        int alphaInt = Math.max(0, Math.min(255, (int)(alpha * 255)));
        int color = (alphaInt << 24) | 0xFFFFFF;

        context.pose().pushPose();
        context.pose().translate(renderX, renderY, 0);
        context.pose().scale(scaleX, scaleY, 1);
        context.pose().translate(-renderX, -renderY, 0);

        // 清除深度缓冲，避免残留的深度值导致显示异常
        context.flush();
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);

        float alphaF = ((color >> 24) & 0xFF) / 255.0f;
        float redF   = ((color >> 16) & 0xFF) / 255.0f;
        float greenF = ((color >> 8)  & 0xFF) / 255.0f;
        float blueF  = ( color        & 0xFF) / 255.0f;

        // 使用自定义 drawTexturedQuad：顶点颜色直接编码 RGBA（含 alpha），
        // 彻底绕开 1.21.1 中 setShaderColor + blit 的 alpha 丢失问题
        int bx1 = (int) Math.floor(drawLeft);
        int bx2 = bx1 + imageWidth;
        int by1 = (int) Math.floor(drawTop);
        int by2 = by1 + imageHeight;

        drawTexturedQuad(context, textureId,
                bx1, bx2, by1, by2,
                0,
                0.0f, 1.0f, 0.0f, 1.0f,
                redF, greenF, blueF, alphaF);

        context.pose().popPose();

        return isFinished;
    }

    /**
     * 绘制带顶点颜色（含 alpha）的纹理四边形。
     * 1.21.1 中 GuiGraphics.blit 内部使用 POSITION_TEX（无顶点颜色），
     * 只能靠全局 setShaderColor 传递颜色，而该机制在 1.21.1 的某些渲染路径下失效，
     * 导致不透明度（淡入淡出）丢失。
     * 本方法改用 POSITION_TEX_COLOR 顶点格式，把 RGBA 直接写进顶点，
     * 与 Fabric 1.20.1/1.21.1 的 DrawContext.drawTexturedQuad 行为一致，alpha 必然生效。
     */
    public static void drawTexturedQuad(GuiGraphics context, ResourceLocation textureId,
                                        int x1, int x2, int y1, int y2,
                                        float z,
                                        float u1, float u2, float v1, float v2,
                                        float red, float green, float blue, float alpha) {
        // 保存当前 RenderSystem.shaderColor（可能在之前的 GUI 元素中已被修改为非 (1,1,1,1)）。
        // 重要：position_tex_color.fsh 中 fragColor = color * ColorModulator，
        // 而 BufferUploader._drawWithShader 内部会从 RenderSystem.shaderColor 读取并设置
        // COLOR_MODULATOR uniform。所以如果 shaderColor 不是 (1,1,1,1)（比如之前被设为 0），
        // 我们的顶点颜色会被 ColorModulator 再乘一次，导致图片完全不显示。
        float[] prevColor = RenderSystem.getShaderColor();
        // 强制将 shaderColor 重置为 (1,1,1,1)，顶点颜色完全由 vertexColor 控制。
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        RenderSystem.setShaderTexture(0, textureId);
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // 注意：GUI 渲染默认禁用 depth test，绝不要在这里 enableDepthTest，
        // 否则 z=0 的顶点会被现有深度缓冲遮挡，导致图片完全不可见。

        BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        int r = (int)(red   * 255.0f);
        int g = (int)(green * 255.0f);
        int b = (int)(blue  * 255.0f);
        int a = (int)(alpha * 255.0f);

        // 应用当前 GuiGraphics 的矩阵变换（translate/scale），保证与 blit 行为一致
        var pose = context.pose().last().pose();
        builder.addVertex(pose, x1, y1, z).setColor(r, g, b, a).setUv(u1, v1);
        builder.addVertex(pose, x1, y2, z).setColor(r, g, b, a).setUv(u1, v2);
        builder.addVertex(pose, x2, y2, z).setColor(r, g, b, a).setUv(u2, v2);
        builder.addVertex(pose, x2, y1, z).setColor(r, g, b, a).setUv(u2, v1);

        BufferUploader.drawWithShader(builder.buildOrThrow());

        // 恢复之前的 shaderColor，避免影响后续 GUI 元素渲染
        RenderSystem.setShaderColor(prevColor[0], prevColor[1], prevColor[2], prevColor[3]);
    }

    // 获取背景图片纹理（带缓存）
    public static ResourceLocation getBackgroundTexture(String imageName) {
        if ("空".equals(imageName) || imageName == null || imageName.isEmpty()) {
            return null;
        }

        if ("默认".equals(imageName)) {
            return null;
        }

        if (FAILED_BACKGROUND_IMAGES.contains(imageName)) {
            return null;
        }

        if (BACKGROUND_TEXTURE_CACHE.containsKey(imageName)) {
            return BACKGROUND_TEXTURE_CACHE.get(imageName);
        }

        try {
            Minecraft mc = Minecraft.getInstance();
            File imageFolder = new File(mc.gameDirectory, "config/better-biome-display/backgrounds/");
            File imageFile = new File(imageFolder, imageName + ".png");

            if (!imageFile.exists()) {
                FAILED_BACKGROUND_IMAGES.add(imageName);
                return null;
            }

            if (imageFile.length() > com.example.darksoulsstylepatch.config.ResourceValidator.getMaxLocalImageBytes()) {
                FAILED_BACKGROUND_IMAGES.add(imageName);
                return null;
            }

            // PNG 炸弹防护：上面的 10MB 只限制"压缩后"大小，一张几 KB 的 PNG 可以解压成几万×几万，
            // 解码前先读头部宽高，像素数超限直接拒绝（否则 NativeImage.read 会先申请几 GB 内存 → OOM 崩客户端）
            int[] pngSize = readPngSize(imageFile);
            if (pngSize != null) {
                long pixels = (long) pngSize[0] * (long) pngSize[1];
                if (pngSize[0] <= 0 || pngSize[1] <= 0 || pixels > com.example.darksoulsstylepatch.config.ResourceValidator.getMaxLocalImagePixels()) {
                    System.err.println("[BBD] 背景图片尺寸过大，已拒绝：" + imageName
                            + " " + pngSize[0] + "x" + pngSize[1]);
                    FAILED_BACKGROUND_IMAGES.add(imageName);
                    return null;
                }
            }

            // [防崩溃] 纯 Java 解码（ImageIO）—— 绕开 NativeImage.read 内部的 STB 原生解码：
            // 实测玩家端崩溃点就在 stbi_load_from_memory（进服时解码背景图）。
            // 只改"怎么读成像素"，缩放/拉伸/淡入淡出等**绘制参数完全不受影响**（像素内容一致）。
            com.mojang.blaze3d.platform.NativeImage image;
            try (java.io.InputStream bgIn = new FileInputStream(imageFile)) {
                java.awt.image.BufferedImage buf = javax.imageio.ImageIO.read(bgIn);
                if (buf == null) {
                    FAILED_BACKGROUND_IMAGES.add(imageName);
                    return null;
                }
                int bw = buf.getWidth(), bh = buf.getHeight();
                if (bw <= 0 || bh <= 0) {
                    FAILED_BACKGROUND_IMAGES.add(imageName);
                    return null;
                }
                image = new com.mojang.blaze3d.platform.NativeImage(bw, bh, false);
                int[] row = new int[bw];
                for (int y = 0; y < bh; y++) {
                    buf.getRGB(0, y, bw, 1, row, 0, bw);
                    for (int x = 0; x < bw; x++) {
                        int argb = row[x];
                        int a = (argb >>> 24) & 0xFF;
                        int r = (argb >>> 16) & 0xFF;
                        int g = (argb >>> 8) & 0xFF;
                        int b = argb & 0xFF;
                        // NativeImage 的颜色是 ABGR 打包（与 GlyphAtlas 的 setPixelRGBA 写法一致）
                        image.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                    }
                }
            }

            int maxSize = 2048;
            if (image.getWidth() > maxSize || image.getHeight() > maxSize) {
                image = scaleImage(image, maxSize, maxSize);
            }

            String safePath = generateSafePath(imageName);
            net.minecraft.client.renderer.texture.DynamicTexture texture = new net.minecraft.client.renderer.texture.DynamicTexture(image);
            ResourceLocation textureId = ResourceLocation.fromNamespaceAndPath("better-biome-display", "background/" + safePath);
            mc.getTextureManager().register(textureId, texture);
            
            texture.upload();

                    BACKGROUND_TEXTURE_CACHE.put(imageName, textureId);
                    BACKGROUND_IMAGE_SIZE_CACHE.put(imageName, new int[]{image.getWidth(), image.getHeight()});
                    return textureId;
        } catch (Exception e) {
            FAILED_BACKGROUND_IMAGES.add(imageName);
            return null;
        }
    }

    // 背景图片允许的最大像素数改由 ResourceValidator.getMaxLocalImagePixels() 提供（client-limits.json 可调）。

    /**
     * 读 PNG 头部（IHDR）里的宽高。非 PNG / 读取失败返回 null（交给后续正常解码路径处理）。
     * 只读前 24 字节，不解析整张图，安全且极快。
     */
    private static int[] readPngSize(File f) {
        try (java.io.InputStream in = new FileInputStream(f)) {
            byte[] head = new byte[24];
            int n = 0;
            while (n < 24) {
                int r = in.read(head, n, 24 - n);
                if (r <= 0) break;
                n += r;
            }
            if (n < 24) return null;
            // PNG 签名
            if ((head[0] & 0xFF) != 0x89 || head[1] != 'P' || head[2] != 'N' || head[3] != 'G') return null;
            // 第一个块必须是 IHDR
            if (head[12] != 'I' || head[13] != 'H' || head[14] != 'D' || head[15] != 'R') return null;
            int w = ((head[16] & 0xFF) << 24) | ((head[17] & 0xFF) << 16) | ((head[18] & 0xFF) << 8) | (head[19] & 0xFF);
            int h = ((head[20] & 0xFF) << 24) | ((head[21] & 0xFF) << 16) | ((head[22] & 0xFF) << 8) | (head[23] & 0xFF);
            return new int[]{w, h};
        } catch (Exception e) {
            return null;
        }
    }

    private static String generateSafePath(String imageName) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] hash = md.digest(imageName.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString().substring(0, 16);
        } catch (Exception e) {
            return "img_" + imageName.hashCode();
        }
    }

    private static com.mojang.blaze3d.platform.NativeImage scaleImage(com.mojang.blaze3d.platform.NativeImage image, int maxWidth, int maxHeight) {
        int originalWidth = image.getWidth();
        int originalHeight = image.getHeight();

        float scale = Math.min((float) maxWidth / originalWidth, (float) maxHeight / originalHeight);
        int newWidth = Math.max(1, (int) (originalWidth * scale));
        int newHeight = Math.max(1, (int) (originalHeight * scale));

        com.mojang.blaze3d.platform.NativeImage scaledImage = new com.mojang.blaze3d.platform.NativeImage(newWidth, newHeight, false);
        
        try {
            for (int y = 0; y < newHeight; y++) {
                for (int x = 0; x < newWidth; x++) {
                    int srcX = (int) (x / scale);
                    int srcY = (int) (y / scale);
                    srcX = Mth.clamp(srcX, 0, originalWidth - 1);
                    srcY = Mth.clamp(srcY, 0, originalHeight - 1);
                    // getPixelRGBA 取原始 ABGR、setPixelRGBA 原样写入（公开方法，不再用反射，避免映射改名失效）
                    scaledImage.setPixelRGBA(x, y, image.getPixelRGBA(srcX, srcY));
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 图片缩放失败，使用原始图片：" + e.getMessage());
            return image;
        }

        return scaledImage;
    }

    // ========== 预览动画（同时播放四个模块） ==========
    public static void renderPreviewAnimationOnly(GuiGraphics context) {
        if (!isPreviewingAnimation) return;

        try {
            renderPreviewAnimationOnlyInternal(context);
        } catch (Exception e) {
            System.err.println("[BBD] 预览动画渲染异常: " + e.getMessage());
            e.printStackTrace();
            // 发生异常时停止预览动画，避免持续崩溃
            isPreviewingAnimation = false;
            previewStartTime = 0;
            if (previewAnimationEndCallback != null) {
                previewAnimationEndCallback.run();
                previewAnimationEndCallback = null;
            }
        }
    }
    
    private static void renderPreviewAnimationOnlyInternal(GuiGraphics context) {
        int screenCenterX = cachedScreenCenterX;
        int screenCenterY = cachedScreenCenterY;
        
        if (screenCenterX == 0 || screenCenterY == 0) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.getWindow() != null) {
                screenCenterX = mc.getWindow().getGuiScaledWidth() / 2;
                screenCenterY = mc.getWindow().getGuiScaledHeight() / 2;
                cachedScreenCenterX = screenCenterX;
                cachedScreenCenterY = screenCenterY;
            } else {
                return;
            }
        }
        
        long currentTime = System.currentTimeMillis();
        long elapsedMs = currentTime - previewStartTime;

        // 直接从配置读取各模块三阶段时间，避免缓存导致修改不生效
        ModConfig.BiomeBackgroundConfig biomeBgCfg = ModConfig.backgroundDisplayConfig.biomeBackground;
        ModConfig.DimensionBackgroundConfig dimBgCfg = ModConfig.backgroundDisplayConfig.defaultDimensionBackground;
        long previewBiomeBgFadeInMs = Math.max(2, biomeBgCfg.getStageTimeInTicks(biomeBgCfg.fadeInStage)) * 50L;
        long previewBiomeBgStayMs = Math.max(2, biomeBgCfg.getStageTimeInTicks(biomeBgCfg.stayStage)) * 50L;
        long previewBiomeBgFadeOutMs = Math.max(2, biomeBgCfg.getStageTimeInTicks(biomeBgCfg.fadeOutStage)) * 50L;
        long previewBiomeBgTotalMs = previewBiomeBgFadeInMs + previewBiomeBgStayMs + previewBiomeBgFadeOutMs;
        long previewDimBgFadeInMs = Math.max(2, dimBgCfg.getStageTimeInTicks(dimBgCfg.fadeInStage)) * 50L;
        long previewDimBgStayMs = Math.max(2, dimBgCfg.getStageTimeInTicks(dimBgCfg.stayStage)) * 50L;
        long previewDimBgFadeOutMs = Math.max(2, dimBgCfg.getStageTimeInTicks(dimBgCfg.fadeOutStage)) * 50L;
        long previewDimBgTotalMs = previewDimBgFadeInMs + previewDimBgStayMs + previewDimBgFadeOutMs;

        long maxTotalMs = Math.max(Math.max(biomeTotalMs, dimensionTotalMs), 
                                   Math.max(previewBiomeBgTotalMs, previewDimBgTotalMs));
        long maxDelayMs = Math.max(Math.max(ModConfig.biomeDisplayConfig.getDisplayDelayInTicks(), ModConfig.dimensionDisplayConfig.getDisplayDelayInTicks()) * 50L,
                                   Math.max(ModConfig.backgroundDisplayConfig.biomeBackground.getDisplayDelayInTicks(), ModConfig.backgroundDisplayConfig.defaultDimensionBackground.getDisplayDelayInTicks()) * 50L);
        
        if (elapsedMs > maxTotalMs + maxDelayMs) {
            isPreviewingAnimation = false;
            previewStartTime = 0;
            if (previewAnimationEndCallback != null) {
                previewAnimationEndCallback.run();
                previewAnimationEndCallback = null;
            }
            return;
        }

        // 计算各模块的显示延迟
        long dimensionDelayMs = ModConfig.dimensionDisplayConfig.getDisplayDelayInTicks() * 50L;
        long biomeDelayMs = ModConfig.biomeDisplayConfig.getDisplayDelayInTicks() * 50L;
        long dimensionBackgroundDelayMs = ModConfig.backgroundDisplayConfig.defaultDimensionBackground.getDisplayDelayInTicks() * 50L;
        long biomeBackgroundDelayMs = ModConfig.backgroundDisplayConfig.biomeBackground.getDisplayDelayInTicks() * 50L;

        // ========== 1. 先渲染维度背景（最下层） ==========
        long dimBgEffectiveMs = elapsedMs - dimensionBackgroundDelayMs;
        if (dimBgEffectiveMs >= 0 && dimBgEffectiveMs <= previewDimBgTotalMs) {
            renderRealBackgroundHUD(
                    context, screenCenterX, screenCenterY,
                    ModConfig.backgroundDisplayConfig.defaultDimensionBackground,
                    dimBgEffectiveMs,
                    previewDimBgFadeInMs, previewDimBgStayMs, 
                    previewDimBgFadeOutMs, previewDimBgTotalMs
            );
        }

        // ========== 2. 再渲染维度文字HUD（下层） ==========
        Minecraft mc = Minecraft.getInstance();
        String previewDimensionId = mc.level != null ? mc.level.dimension().location().toString() : "";
        ModConfig.DimensionDisplayConfig previewDimConfig = getDimensionDisplayConfig(previewDimensionId);
        
        long previewDimDelayMs = previewDimConfig.getDisplayDelayInTicks() * 50L;
        long previewDimFadeInMs = Math.max(2, previewDimConfig.getStageTimeInTicks(previewDimConfig.fadeInStage)) * 50L;
        long previewDimStayMs = Math.max(2, previewDimConfig.getStageTimeInTicks(previewDimConfig.stayStage)) * 50L;
        long previewDimFadeOutMs = Math.max(2, previewDimConfig.getStageTimeInTicks(previewDimConfig.fadeOutStage)) * 50L;
        long previewDimTotalMs = previewDimFadeInMs + previewDimStayMs + previewDimFadeOutMs;
        
        long dimEffectiveMs = elapsedMs - previewDimDelayMs;
        if (dimEffectiveMs >= 0 && dimEffectiveMs <= previewDimTotalMs) {
            renderRealModuleHUD(
                    context, screenCenterX, screenCenterY,
                    getCurrentDimensionText(), false,
                    dimEffectiveMs,
                    previewDimFadeInMs, previewDimStayMs, previewDimFadeOutMs, previewDimTotalMs,
                    previewDimConfig
            );
        }

        // ========== 3. 再渲染群系背景（上层） ==========
        long biomeBgEffectiveMs = elapsedMs - biomeBackgroundDelayMs;
        if (biomeBgEffectiveMs >= 0 && biomeBgEffectiveMs <= previewBiomeBgTotalMs) {
            renderRealBackgroundHUD(
                    context, screenCenterX, screenCenterY,
                    ModConfig.backgroundDisplayConfig.biomeBackground,
                    biomeBgEffectiveMs,
                    previewBiomeBgFadeInMs, previewBiomeBgStayMs, 
                    previewBiomeBgFadeOutMs, previewBiomeBgTotalMs
            );
        }

        // ========== 4. 最后渲染群系文字HUD（最上层） ==========
        long biomeEffectiveMs = elapsedMs - biomeDelayMs;
        if (biomeEffectiveMs >= 0 && biomeEffectiveMs <= biomeTotalMs) {
            renderRealModuleHUD(
                    context, screenCenterX, screenCenterY,
                    getCurrentBiomeText(), false,
                    biomeEffectiveMs,
                    biomeFadeInMs, biomeStayMs, biomeFadeOutMs, biomeTotalMs,
                    ModConfig.biomeDisplayConfig
            );
        }
    }

    // 启动预览动画
    private static Runnable previewAnimationEndCallback;

    public static void startPreviewAnimation(Runnable endCallback) {
        startPreviewAnimation(endCallback, true, null);
    }

    public static void startPreviewAnimation(Runnable endCallback, boolean playSound, String soundDimensionId) {
        stopPreviewAnimation();
        // 预览动画开始前，确保缓存的配置值（三阶段时间等）是最新的
        markConfigDirty();
        updateAllConfigValues();
        isPreviewingAnimation = true;
        previewStartTime = System.currentTimeMillis();
        previewAnimationEndCallback = endCallback;

        if (playSound) {
            // 预览动画的播放音效按"预览音效"处理：绕过冷却、且会打断当前正在播的音效
            if (soundDimensionId != null && !soundDimensionId.isEmpty()) {
                playPreviewSound(false, soundDimensionId);
            } else {
                playPreviewSound(true, null);
            }
        }
    }

    public static void startPreviewAnimation() {
        startPreviewAnimation(null, true, null);
    }

    // 停止预览动画
    public static void stopPreviewAnimation() {
        isPreviewingAnimation = false;
        previewStartTime = 0;
        previewAnimationEndCallback = null;
        previewLastTimeNanos = 0;
        previewAccumulatedProgress = 0.0f;
    }

    // ========== 核心渲染方法（通用，支持群系和维度配置） ==========
    public static boolean renderRealModuleHUD(GuiGraphics context, int screenCenterX, int screenCenterY,
                                               Component displayText, boolean isDebounceFinal, long elapsedMs,
                                               long fadeInMs, long stayMs, long fadeOutMs, long totalMs,
                                               Object configObj) {
        try {
            return renderRealModuleHUDInternal(context, screenCenterX, screenCenterY,
                    displayText, isDebounceFinal, elapsedMs,
                    fadeInMs, stayMs, fadeOutMs, totalMs, configObj);
        } catch (Exception e) {
            System.err.println("[BBD] 模块HUD渲染异常: " + e.getMessage());
            e.printStackTrace();
            return true;
        }
    }
    
    private static boolean renderRealModuleHUDInternal(GuiGraphics context, int screenCenterX, int screenCenterY,
                                               Component displayText, boolean isDebounceFinal, long elapsedMs,
                                               long fadeInMs, long stayMs, long fadeOutMs, long totalMs,
                                               Object configObj) {
        Minecraft mc = Minecraft.getInstance();
        // 预览模式下允许无 world/player，设置界面预览动画需要正常渲染
        if (!isPreviewingAnimation && (mc.player == null || mc.level == null)) return true;

        // 提取配置参数（根据类型判断是群系还是维度）
        int baseX, baseY, fontSize;
        boolean shadowEnabled, softShadowEnabled;
        int shadowX, shadowY;
        ModConfig.Stage fadeInStage, stayStage, fadeOutStage;
        ModConfig.TextAlign textAlign;
        int outlineWidth;

        String selectedFont = ModConfig.fontConfig.selectedFont;
        int fontResolution = ModConfig.fontConfig.fontResolution;

        if (configObj instanceof ModConfig.BiomeDisplayConfig) {
            ModConfig.BiomeDisplayConfig config = (ModConfig.BiomeDisplayConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            fontSize = config.fontSize;
            shadowEnabled = config.shadowEnabled;
            softShadowEnabled = config.softShadowEnabled;
            shadowX = config.shadowX;
            shadowY = config.shadowY;
            fadeInStage = config.fadeInStage;
            stayStage = config.stayStage;
            fadeOutStage = config.fadeOutStage;
            textAlign = config.textAlign;
            outlineWidth = config.outlineWidth;
            selectedFont = config.selectedFont;
            fontResolution = config.fontResolution;
        } else {
            ModConfig.DimensionDisplayConfig config = (ModConfig.DimensionDisplayConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            fontSize = config.fontSize;
            shadowEnabled = config.shadowEnabled;
            softShadowEnabled = config.softShadowEnabled;
            shadowX = config.shadowX;
            shadowY = config.shadowY;
            fadeInStage = config.fadeInStage;
            stayStage = config.stayStage;
            fadeOutStage = config.fadeOutStage;
            textAlign = config.textAlign;
            outlineWidth = config.outlineWidth;
            selectedFont = config.selectedFont;
            fontResolution = config.fontResolution;
        }

        float alpha;
        boolean isFinished = false;

        boolean constantMode = isConstantDisplay(fadeInStage, stayStage, fadeOutStage);

        ModConfig.Stage fromStage = null;
        ModConfig.Stage toStage = null;
        float progress = 0.0f;

        if (!constantMode) {
            if (elapsedMs <= fadeInMs) {
                progress = (float) elapsedMs / fadeInMs;
                progress = easeCubicInOut(progress);
                fromStage = fadeInStage;
                toStage = stayStage;
            } else if (elapsedMs <= fadeInMs + stayMs) {
                fromStage = stayStage;
                toStage = stayStage;
                progress = 1.0f;
            } else if (elapsedMs <= totalMs) {
                progress = (float) (elapsedMs - fadeInMs - stayMs) / fadeOutMs;
                progress = easeCubicInOut(progress);
                fromStage = stayStage;
                toStage = fadeOutStage;
            } else {
                alpha = 0;
                isFinished = true;
                return isFinished;
            }
        }

        FloatStage currentStage;
        if (constantMode) {
            currentStage = interpolateFloatStage(stayStage, stayStage, 1.0f);
        } else {
            currentStage = interpolateFloatStage(fromStage, toStage, progress);
        }

        float renderX = (float) screenCenterX + baseX + currentStage.x;
        float renderY = (float) screenCenterY + baseY + currentStage.y;

        alpha = currentStage.opacity / 100.0f;

        int alphaInt = Math.max(0, Math.min(255, (int)(alpha * 255)));
        int colorR = Math.max(0, Math.min(255, (int) currentStage.r));
        int colorG = Math.max(0, Math.min(255, (int) currentStage.g));
        int colorB = Math.max(0, Math.min(255, (int) currentStage.b));
        int textColor = (alphaInt << 24) | (colorR << 16) | (colorG << 8) | colorB;

        float fontSizeScale = Math.max(0.01f, fontSize / 100.0f);

        float stageScaleX = Math.max(0.01f, currentStage.scaleX / 100.0f);
        float stageScaleY = Math.max(0.01f, currentStage.scaleY / 100.0f);
        float totalScaleX = fontSizeScale * stageScaleX;
        float totalScaleY = fontSizeScale * stageScaleY;

        // 计算文字在原生坐标系下的实际绘制矩形
        // 这是缩放前的尺寸，不受fontSizeScale影响
        float textWidth;
        float fontHeight;
        float drawLeft;
        float drawTop = renderY;

        ensureFontLoaded(selectedFont, fontResolution);
        // 与 drawTextWithFont 使用完全相同的判断条件，避免预览HUD正常但显示HUD错位的问题
        boolean useCustomFont = !"默认".equals(selectedFont) && customFontRenderer != null;
        if (useCustomFont) {
            textWidth = customFontRenderer.getStringWidth(displayText.getString(), 1.0f);
            fontHeight = getCustomFontHeight();
        } else {
            Font defaultRenderer = Minecraft.getInstance().font;
            textWidth = defaultRenderer.width(displayText);
            fontHeight = defaultRenderer.lineHeight;
        }

        // 根据对齐方式计算绘制位置
        switch (textAlign) {
            case LEFT:
                drawLeft = renderX - textWidth;
                break;
            case RIGHT:
                drawLeft = renderX;
                break;
            case CENTER:
            default:
                drawLeft = renderX - textWidth / 2.0f;
                break;
        }

        // 缩放轴心 = 绘制矩形的几何中心
        float pivotX = drawLeft + textWidth / 2.0f;   // = renderX
        float pivotY = drawTop + fontHeight / 2.0f;

        // 单步缩放：围绕文字几何中心进行
        // 这样缩放时文字中心位置保持不变
        context.pose().pushPose();
        context.pose().translate(pivotX, pivotY, 0);
        context.pose().scale(totalScaleX, totalScaleY, 1);
        context.pose().translate(-pivotX, -pivotY, 0);

        // 柔和阴影
        if (shadowEnabled && alphaInt > 0) {
            // 确保混合模式正确
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();

            if (softShadowEnabled) {
                int softShadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.25f)));
                int softShadowColor = (softShadowAlphaInt << 24) | 0x000000;
                context.pose().pushPose();
                float softShadowOffsetX = (float) (shadowX + 1) / fontSizeScale / 2.0f;
                float softShadowOffsetY = (float) (shadowY + 1) / fontSizeScale / 2.0f;
                context.pose().translate(softShadowOffsetX, softShadowOffsetY, 0);
                drawTextWithFont(context, displayText, drawLeft, drawTop, softShadowColor, false, 0, 1.0f, selectedFont, fontResolution);
                context.pose().popPose();
                context.flush();
            }

            // 普通阴影
            int shadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            context.pose().pushPose();
            float shadowOffsetX = (float) shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float) shadowY / fontSizeScale / 2.0f;
            context.pose().translate(shadowOffsetX, shadowOffsetY, 0);
            drawTextWithFont(context, displayText, drawLeft, drawTop, shadowColor, false, 0, 1.0f, selectedFont, fontResolution);
            context.pose().popPose();
            context.flush();
        }

        // 主文字
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        drawTextWithFont(context, displayText, drawLeft, drawTop, textColor, false, outlineWidth, fontSizeScale, selectedFont, fontResolution);
        context.flush();

        // 恢复矩阵
        context.pose().popPose();

        return isFinished;
    }

    // ========== 字体相关方法（两个模块共享） ==========
    private static void ensureFontLoaded() {
        if (customFontRenderer == null && !lazyLoadAttempted) {
            if (!"默认".equals(ModConfig.fontConfig.selectedFont)) {
                reloadCustomFont(ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
                // 只有加载成功才标记为已尝试，失败允许下次重试
                if (customFontRenderer != null) {
                    lazyLoadAttempted = true;
                }
            }
        }
    }

    public static void ensureFontLoaded(String fontName, int resolution) {
        int maxOutlineThickness = Math.max(0, Math.max(
                ModConfig.biomeDisplayConfig.outlineWidth,
                ModConfig.dimensionDisplayConfig.outlineWidth
        ));
        for (ModConfig.DimensionDisplayConfig.CustomDimensionConfig custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
            maxOutlineThickness = Math.max(maxOutlineThickness, custom.config.outlineWidth);
        }
        
        if (!"默认".equals(fontName) && 
            (!fontName.equals(currentLoadedFont) || 
             resolution != currentLoadedResolution || 
             maxOutlineThickness != currentLoadedOutlineThickness)) {
            reloadCustomFont(fontName, resolution);
        }
    }

    public static void invalidateFontState() {
        currentLoadedFont = null;
        currentLoadedResolution = 0;
        currentLoadedOutlineThickness = -1;
        lazyLoadAttempted = false;
        synchronized (WARNED_MISSING_FONTS) {
            WARNED_MISSING_FONTS.clear();
        }
        synchronized (FONT_MISS_COOLDOWN) {
            FONT_MISS_COOLDOWN.clear();
        }
    }

    /** 用户重新选择某个字体时清除该字体的失败记忆，让新放入的文件能立刻重试。 */
    public static void clearFontFailuresFor(String fontName) {
        if (fontName == null) return;
        String prefix = fontName + "_";
        try {
            synchronized (WARNED_MISSING_FONTS) {
                WARNED_MISSING_FONTS.removeIf(k -> k != null && k.startsWith(prefix));
            }
            synchronized (FONT_MISS_COOLDOWN) {
                FONT_MISS_COOLDOWN.keySet().removeIf(k -> k != null && k.startsWith(prefix));
            }
        } catch (Exception ignored) {
        }
    }

    private static void drawTextWithFont(GuiGraphics context, Component text, float x, float y, int color) {
        drawTextWithFont(context, text, x, y, color, true, 0, 1.0f, ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
    }

    private static void drawTextWithFont(GuiGraphics context, Component text, float x, float y, int color, boolean centered) {
        drawTextWithFont(context, text, x, y, color, centered, 0, 1.0f, ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
    }

    private static void drawTextWithFont(GuiGraphics context, Component text, float x, float y, int color, boolean centered, int outlineWidth, float fontSizeScale) {
        drawTextWithFont(context, text, x, y, color, centered, outlineWidth, fontSizeScale, ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
    }

    private static void drawTextWithFont(GuiGraphics context, Component text, float x, float y, int color, boolean centered, int outlineWidth, float fontSizeScale, String fontName, int fontResolution) {
        String textStr = text.getString();
        Font defaultRenderer = Minecraft.getInstance().font;
        ensureFontLoaded(fontName, fontResolution);
        if (customFontRenderer != null) {
            float extraScale = 1.0f;
            float textWidth = customFontRenderer.getStringWidth(textStr, extraScale);
            float drawX = centered ? x - textWidth / 2 : x;
            if (outlineWidth > 0) {
                int alpha = (color >> 24) & 0xFF;
                int outlineColor = (alpha << 24) | 0x000000;
                customFontRenderer.drawStringWithOutline(context, textStr, drawX, y, color, outlineColor, extraScale);
            } else {
                customFontRenderer.drawString(context, textStr, drawX, y, color, extraScale);
            }
        } else {
            float textWidth = defaultRenderer.width(text);
            float drawX = centered ? x - textWidth / 2 : x;

            // 使用 setShaderColor 传递颜色+alpha（与自定义字体相同方式）
            int a = (color >> 24) & 0xFF;
            int r = (color >> 16) & 0xFF;
            int g = (color >> 8)  & 0xFF;
            int b =  color        & 0xFF;
            RenderSystem.setShaderColor(r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f);
            context.drawString(defaultRenderer, text, (int) drawX, (int) y, 0xFFFFFFFF, false);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    // 公共字体方法（供设置界面调用）
    public static boolean hasCustomFont() {
        ensureFontLoaded();
        return customFontRenderer != null;
    }

    public static int getCustomFontStringWidth(String text, float extraScale) {
        ensureFontLoaded();
        return customFontRenderer != null ? Math.round(customFontRenderer.getStringWidth(text, extraScale)) : 0;
    }

    public static void drawCustomFontString(GuiGraphics context, String text, float x, float y, int color, float extraScale) {
        ensureFontLoaded();
        if (customFontRenderer != null) {
            customFontRenderer.drawString(context, text, x, y, color, extraScale);
        }
    }

    public static int getCustomFontStringWidth(String text) {
        return getCustomFontStringWidth(text, 1.0f);
    }

    // 获取自定义字体的几何中心偏移量（基准大小下，相对于基线向上的像素数）
    // 供设置界面预览HUD计算缩放中心点使用，保持和真实HUD一致
    public static float getCustomFontCenterOffsetBase() {
        ensureFontLoaded();
        if (customFontRenderer != null) {
            FontData fontData = customFontRenderer.getFontData();
            return (fontData.baseAscent + fontData.baseDescent) * fontData.alignmentScale / 2.0f;
        }
        return 4.5f; // 默认字体回退值
    }

    // 获取自定义字体的总高度（基准大小下）
    public static float getCustomFontHeight() {
        ensureFontLoaded();
        if (customFontRenderer != null) {
            FontData fontData = customFontRenderer.getFontData();
            return (fontData.baseAscent + fontData.baseDescent) * fontData.alignmentScale;
        }
        return 9.0f; // 默认字体回退值（fontHeight约9像素）
    }

    public static void drawCustomFontString(GuiGraphics context, String text, int x, int y, int color) {
        drawCustomFontString(context, text, x, y, color, 1.0f);
    }

    public static void drawCustomFontStringWithOutline(GuiGraphics context, String text, float x, float y, int color, float extraScale) {
        ensureFontLoaded();
        if (customFontRenderer != null) {
            customFontRenderer.drawStringWithOutline(context, text, x, y, color, color, extraScale);
        }
    }

    // 重新加载字体（两个模块共享）
    public static void reloadCustomFont() {
        reloadCustomFont(ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
    }

    public static void reloadCustomFont(String fontName, int resolution) {
        try {

            if ("默认".equals(fontName)) {
                customFontRenderer = null;
                currentLoadedFont = "默认";
                currentLoadedResolution = resolution;
                currentLoadedOutlineThickness = 0;
                lazyLoadAttempted = false;
                return;
            }

            int outlineThickness = Math.max(0, Math.max(
                    ModConfig.biomeDisplayConfig.outlineWidth,
                    ModConfig.dimensionDisplayConfig.outlineWidth
            ));
            for (ModConfig.DimensionDisplayConfig.CustomDimensionConfig custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
                outlineThickness = Math.max(outlineThickness, custom.config.outlineWidth);
            }

            String cacheKey = fontName + "_" + resolution + "_" + outlineThickness;

            // [拖动冻结] 绝不新光栅化（防高频崩 native），但允许"零成本换指针"：
            //   ① 该"字体+清晰度+描边"组合已烘焙过 → 直接用（同一帧里另一个模块的预览照旧正确 ✔）
            //   ② 没烘焙过（= 正在拖的那个新参数）→ 退回"该字体上次显示的样子"（拖动中预览不实时变化 ✔）
            if (freezeFontReload) {
                FontRenderer frozenRenderer = FONT_CACHE.get(cacheKey);
                if (frozenRenderer == null) {
                    frozenRenderer = LAST_FONT_RENDERER.get(fontName);
                }
                if (frozenRenderer != null) {
                    customFontRenderer = frozenRenderer;
                    currentLoadedFont = fontName;
                    currentLoadedResolution = resolution;
                    currentLoadedOutlineThickness = outlineThickness;
                }
                return;
            }

            // 已经判定过"本地没有这个字体/加载失败" → 直接回退默认字体：不读盘、不重复打印
            if (WARNED_MISSING_FONTS.contains(cacheKey)) {
                customFontRenderer = null;
                currentLoadedFont = "默认";
                currentLoadedResolution = resolution;
                currentLoadedOutlineThickness = outlineThickness;
                return;
            }
            if (FONT_CACHE.containsKey(cacheKey)) {
                customFontRenderer = FONT_CACHE.get(cacheKey);
                LAST_FONT_RENDERER.put(fontName, customFontRenderer);
                currentLoadedFont = fontName;
                currentLoadedResolution = resolution;
                currentLoadedOutlineThickness = outlineThickness;
                lazyLoadAttempted = false;
                return;
            }

            Minecraft mc = Minecraft.getInstance();
            File fontFolder = new File(mc.gameDirectory, "config/better-biome-display/fonts/");
            File fontFile = null;

            File[] files = fontFolder.listFiles();
            if (files != null) {
                for (File f : files) {
                    String name = f.getName();
                    String nameWithoutExt = name.substring(0, name.lastIndexOf('.'));
                    if (nameWithoutExt.equals(fontName)) {
                        fontFile = f;
                        break;
                    }
                }
            }

            if (fontFile != null && fontFile.exists()
                    && com.example.darksoulsstylepatch.config.ResourceValidator.isLocalFontUsable(fontFile)) {
                FontData fontData = FontLoader.loadFont(fontFile, resolution, outlineThickness);
                customFontRenderer = new FontRenderer(fontData);
                FONT_CACHE.put(cacheKey, customFontRenderer);
                LAST_FONT_RENDERER.put(fontName, customFontRenderer);
                currentLoadedFont = fontName;
                currentLoadedResolution = resolution;
                currentLoadedOutlineThickness = outlineThickness;
                lazyLoadAttempted = false;
            } else {
                customFontRenderer = null;
                currentLoadedFont = "默认";
                // 记下失败状态：之后不再每帧读盘/刷同样的日志（调整上限或重新选择字体时会清除）
                WARNED_MISSING_FONTS.add(cacheKey);
                FONT_MISS_COOLDOWN.put(cacheKey, System.currentTimeMillis() + FONT_MISS_COOLDOWN_MS);
                System.err.println("[BBD] 字体文件不存在：" + fontName);
            }
        } catch (Exception e) {
            System.err.println("[BBD] 字体加载失败：" + e.getMessage());
            e.printStackTrace();
            customFontRenderer = null;
            currentLoadedFont = "默认";
        }
    }

    // ========== 获取名称方法 ==========
    // ========== 公共：获取维度名称（四层兜底） ==========
    public static Component getDimensionName(ResourceLocation dimensionId) {
        if (dimensionId == null) {
            return Component.translatable("better-biome-display.unknown_dimension");
        }
        String namespace = dimensionId.getNamespace();
        String path = dimensionId.getPath();

        // 第一层：原版三个维度，使用 mod 自己的翻译键（跟随游戏语言，支持简中/繁中/英文等多语言），
        // 不依赖 dimension.* 原版键（某些环境该键无法正确解析）
        if ("minecraft".equals(namespace)) {
            switch (path) {
                case "overworld": return Component.translatable("better-biome-display.dimension.overworld");
                case "the_nether": return Component.translatable("better-biome-display.dimension.the_nether");
                case "the_end": return Component.translatable("better-biome-display.dimension.the_end");
            }
        }

        // 第二层：标准翻译键 dimension.namespace.path
        Component result = Component.translatable("dimension." + namespace + "." + path);
        if (!result.getString().startsWith("dimension.")) {
            return result;
        }

        // 第三层：备选翻译键 dimension_type.namespace.path
        result = Component.translatable("dimension_type." + namespace + "." + path);
        if (!result.getString().startsWith("dimension_type.")) {
            return result;
        }

        // 第四层：美化路径名（下划线变空格，首字母大写）
        String prettyName = prettifyDimensionPath(path);
        return Component.literal(prettyName);
    }

    // 辅助：把维度路径名美化成正常英文
    // 比如 the_nether → The Nether
    // 比如 twilight_forest → Twilight Forest
    private static String prettifyDimensionPath(String path) {
        String[] words = path.split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            if (i > 0) sb.append(" ");
            if (words[i].length() > 0) {
                sb.append(Character.toUpperCase(words[i].charAt(0)));
                sb.append(words[i].substring(1).toLowerCase());
            }
        }
        return sb.toString();
    }

    // ========== 群系名称获取（两层兜底，和维度对齐） ==========
    public static Component getBiomeName(ResourceLocation biomeId) {
        if (biomeId == null) {
            return Component.translatable("better-biome-display.unknown_biome");
        }
        String namespace = biomeId.getNamespace();
        String path = biomeId.getPath();

        // 第一层：标准翻译键 biome.namespace.path
        Component result = Component.translatable("biome." + namespace + "." + path);
        if (!result.getString().startsWith("biome.")) {
            return result;
        }

        // 第二层：美化路径名（下划线变空格，首字母大写）
        // 比如 twilight_forest → Twilight Forest
        String prettyName = prettifyBiomePath(path);
        return Component.literal(prettyName);
    }

    // 辅助：把群系路径名美化成正常英文
    private static String prettifyBiomePath(String path) {
        String[] words = path.split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            if (i > 0) sb.append(" ");
            if (words[i].length() > 0) {
                sb.append(Character.toUpperCase(words[i].charAt(0)));
                sb.append(words[i].substring(1).toLowerCase());
            }
        }
        return sb.toString();
    }

    private static Component getCurrentBiomeText() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return Component.translatable("better-biome-display.unknown_biome");
        }
        BlockPos pos = mc.player.blockPosition();
        Holder<net.minecraft.world.level.biome.Biome> biomeEntry = mc.level.getBiome(pos);
        var biomeKey = biomeEntry.unwrapKey().orElse(null);
        if (biomeKey == null) {
            return Component.translatable("better-biome-display.unknown_biome");
        }
        ResourceLocation biomeId = biomeKey.location();
        return getBiomeName(biomeId);
    }

    private static Component getCurrentDimensionText() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return Component.translatable("better-biome-display.unknown_dimension");
        }
        var dimensionKey = mc.level.dimension();
        ResourceLocation dimensionId = dimensionKey.location();
        return getDimensionName(dimensionId);
    }

    // 阶段插值（整数版本，保留兼容）
    private static ModConfig.Stage interpolateStage(ModConfig.Stage from, ModConfig.Stage to, float progress) {
        progress = Math.max(0.0f, Math.min(1.0f, progress));
        ModConfig.Stage result = new ModConfig.Stage();
        result.x = from.x + Math.round((to.x - from.x) * progress);
        result.y = from.y + Math.round((to.y - from.y) * progress);
        result.r = from.r + Math.round((to.r - from.r) * progress);
        result.g = from.g + Math.round((to.g - from.g) * progress);
        result.b = from.b + Math.round((to.b - from.b) * progress);
        result.opacity = Math.round(from.opacity + (to.opacity - from.opacity) * progress);
        result.scaleX = Math.round(from.scaleX + (to.scaleX - from.scaleX) * progress);
        result.scaleY = Math.round(from.scaleY + (to.scaleY - from.scaleY) * progress);
        return result;
    }
    
    // 浮点阶段数据（用于高精度插值）
    private static class FloatStage {
        float x, y;
        float scaleX, scaleY;
        float opacity;
        float r, g, b;
    }
    
    // 阶段插值（浮点版本，用于平滑动画）
    private static FloatStage interpolateFloatStage(ModConfig.Stage from, ModConfig.Stage to, float progress) {
        progress = Math.max(0.0f, Math.min(1.0f, progress));
        FloatStage result = new FloatStage();
        result.x = from.x + (to.x - from.x) * progress;
        result.y = from.y + (to.y - from.y) * progress;
        result.scaleX = from.scaleX + (to.scaleX - from.scaleX) * progress;
        result.scaleY = from.scaleY + (to.scaleY - from.scaleY) * progress;
        result.opacity = from.opacity + (to.opacity - from.opacity) * progress;
        result.r = from.r + (to.r - from.r) * progress;
        result.g = from.g + (to.g - from.g) * progress;
        result.b = from.b + (to.b - from.b) * progress;
        return result;
    }
    
    // 缓动函数 - Smoothstep（平滑步进）
    private static float easeSmoothstep(float t) {
        return t * t * (3.0f - 2.0f * t);
    }
    
    // 缓动函数 - Cubic In-Out（三次方缓入缓出）
    private static float easeCubicInOut(float t) {
        return t < 0.5f ? 4.0f * t * t * t : 1.0f - (float) Math.pow(-2.0f * t + 2.0f, 3.0f) / 2.0f;
    }
    
    // 缓动函数 - Quintic In-Out（五次方缓入缓出）
    private static float easeQuinticInOut(float t) {
        return t < 0.5f ? 16.0f * t * t * t * t * t : 1.0f - (float) Math.pow(-2.0f * t + 2.0f, 5.0f) / 2.0f;
    }
}

