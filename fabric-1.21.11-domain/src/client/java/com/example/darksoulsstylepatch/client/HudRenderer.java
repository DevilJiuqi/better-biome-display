package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.client.font.FontData;
import com.example.darksoulsstylepatch.client.font.FontLoader;
import com.example.darksoulsstylepatch.client.font.FontRenderer;
import com.example.darksoulsstylepatch.config.ModConfig;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.sound.SoundCategory;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix3x2f;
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
import java.util.function.Supplier;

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

    // ========== 常驻显示模式状态（三阶段不透明度全100%时自动启用） ==========
    private static Text biomeConstantText = null;
    private static Text dimensionConstantText = null;
    private static boolean biomeBackgroundConstantActive = false;
    private static boolean dimensionBackgroundConstantActive = false;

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

    // 背景纹理缓存上限（LRU，按"最近使用"淘汰）。
    // **测试值 = 1**：只保留当前正在用的那一张，用来验证"淘汰时真的释放了显存"。
    // 正式建议 8（8 × 16MB ≈ 128MB 封顶）。
    private static final int MAX_BACKGROUND_CACHE_SIZE_GAME = 8;
    private static final int MAX_BACKGROUND_CACHE_SIZE_SETTINGS = 8;
    private static final Map<String, Identifier> BACKGROUND_TEXTURE_CACHE = Collections.synchronizedMap(new LinkedHashMap<String, Identifier>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Identifier> eldest) {
            int maxSize = isInSettingsScreen ? MAX_BACKGROUND_CACHE_SIZE_SETTINGS : MAX_BACKGROUND_CACHE_SIZE_GAME;
            if (size() > maxSize) {
                int[] sz = BACKGROUND_IMAGE_SIZE_CACHE.get(eldest.getKey());
                long bytes = sz != null ? (long) sz[0] * (long) sz[1] * 4L : 0L;
                BACKGROUND_IMAGE_SIZE_CACHE.remove(eldest.getKey());
                // **必须销毁纹理**：只从 Map 里删掉的话，显存里那张图还在（真正的泄漏来源）
                destroyTextureSafe(eldest.getValue());
                bgDestroyedCount++;
                com.example.darksoulsstylepatch.util.BbdLog.diag(
                        "[BBD-DIAG] 背景纹理淘汰: " + eldest.getKey()
                                + " 释放≈" + (bytes / 1048576L) + "MB"
                                + " 当前=" + (size() - 1) + "张 上限=" + maxSize
                                + " 累计加载=" + bgLoadedCount + " 销毁=" + bgDestroyedCount);
                return true;
            }
            return false;
        }
    });

    // ===== 纹理统计（用于验证"淘汰时真的释放了"） =====
    private static int bgLoadedCount = 0;
    private static int bgDestroyedCount = 0;
    private static long lastMemStatsLogMs = 0L;
    /** 上次见到的本地资源上限配置版本（client-limits.json 变化时批量失效背景/字体的旧缓存与失败记忆）。 */
    private static long lastResourceLimitsVersion = -1L;

    /**
     * 定时打印内存/纹理统计（每 30 秒一次）。
     *
     * 说明：
     *   · Java 堆是**真实值**（Runtime 能拿到）；
     *   · 纹理占用是**估算值**（宽×高×4 字节），GPU 显存 Java 侧无法精确读取；
     *   · "累计加载 / 销毁"能直接证明淘汰有没有触发释放。
     */
    public static void logMemoryStats() {
        try {
            long now = System.currentTimeMillis();
            if (now - lastMemStatsLogMs < 30000L) return;
            lastMemStatsLogMs = now;

            Runtime rt = Runtime.getRuntime();
            long usedMb = (rt.totalMemory() - rt.freeMemory()) / 1048576L;
            long maxMb = rt.maxMemory() / 1048576L;

            long bgBytes = 0L;
            java.util.Map<String, Identifier> bgView = BACKGROUND_TEXTURE_CACHE;
            synchronized (bgView) {
                for (String k : bgView.keySet()) {
                    int[] sz = BACKGROUND_IMAGE_SIZE_CACHE.get(k);
                    if (sz != null) bgBytes += (long) sz[0] * (long) sz[1] * 4L;
                }
            }

            com.example.darksoulsstylepatch.util.BbdLog.diag(
                    "[BBD-DIAG] 内存统计: 堆=" + usedMb + "MB/" + maxMb + "MB"
                            + " | 背景纹理=" + bgView.size() + "张/≈" + (bgBytes / 1048576L) + "MB"
                            + "（累计加载=" + bgLoadedCount + " 销毁=" + bgDestroyedCount + "）"
                            + " | 领域贴图=" + com.example.darksoulsstylepatch.domain.client.DomainHudManager.textureStats());
        } catch (Exception ignored) {
        }
    }

    /** 销毁一个 GL 纹理（异常/空值都吞掉，避免淘汰路径把游戏搞崩）。 */
    private static void destroyTextureSafe(Identifier id) {
        if (id == null) return;
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc != null) mc.getTextureManager().destroyTexture(id);
        } catch (Exception ignored) {
        }
    }

    private static final Set<String> FAILED_BACKGROUND_IMAGES = Collections.synchronizedSet(new HashSet<>());
    
    private static final Map<String, ModConfig.DimensionBackgroundConfig> DIMENSION_BACKGROUND_CONFIG_CACHE = Collections.synchronizedMap(new HashMap<>());
    
    private static final Map<String, ModConfig.DimensionSoundConfig> DIMENSION_SOUND_CONFIG_CACHE = Collections.synchronizedMap(new HashMap<>());
    
    private static final Map<String, ModConfig.DimensionDisplayConfig> DIMENSION_DISPLAY_CONFIG_CACHE = Collections.synchronizedMap(new HashMap<>());
    
    // 音效 PCM 缓存上限（内存，不是显存）：最多留 8 条解码后的 PCM。
    // 注意：一条长音效（3 分钟）的 PCM 约 30MB，8 条最坏约 240MB；实际领域音效都很短。
    private static final int MAX_SOUND_CACHE_SIZE = 8;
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

    /**
     * [崩溃修复③] 字体"本地没有"的冷却表：key → 冷却结束时间。
     * 以前同一字体每帧/每次拖动都会重新走一遍"找文件 → 失败 → 刷日志"（探针里
     * `仿宋_20_0 文件=null` 反复出现就是它 ✗），白耗流程还干扰判断；现在失败后 N 秒内不再尝试 ✔。
     */
    private static final java.util.Map<String, Long> FONT_MISS_COOLDOWN = new java.util.HashMap<>();
    private static final long FONT_MISS_COOLDOWN_MS = 10_000L;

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
            // 淘汰最久未用：先释放其 native 内存再移除
            FontRenderer old = eldest.getValue();
            if (old != null && old != customFontRenderer) {
                // **不当场销毁**：此刻渲染线程可能还在用它的 native 缓冲/纹理 → 当场 close 会写坏 native 堆。
                // 先放进"待回收"，等下一 tick 开头（安全点）由 drainPendingFontDispose() 统一释放。
                PENDING_FONT_DISPOSE.add(old);
            }
            return true;
        }
    });
    private static String currentLoadedFont = "默认";
    private static int currentLoadedResolution = 4;
    private static int currentLoadedOutlineThickness = 0;
    private static boolean lazyLoadAttempted = false;
    /** 已提示过"字体文件不存在"的字体名（每帧都会重试加载，这里只提示一次，避免刷屏；字体设置变化时重置）。 */
    private static final java.util.Set<String> WARNED_MISSING_FONTS =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** 清空字体缓存并释放全部 native 内存（退出游戏/重载资源时调用）。 */
    private static void clearFontCache() {
        synchronized (FONT_CACHE) {
            for (FontRenderer fr : new ArrayList<>(FONT_CACHE.values())) {
                if (fr != null && fr != customFontRenderer) {
                    try {
                        fr.close();
                    } catch (Exception ignored) {
                    }
                }
            }
            FONT_CACHE.clear();
        }
    }

    // delta时间获取方法缓存
    private static Method deltaMethod = null;
    private static boolean isFloatDelta = false;

    // 帧率优化：缓存矩阵对象
    private static final Matrix3x2f tempMatrix = new Matrix3x2f();
    private static final Matrix3x2f shadowMatrix = new Matrix3x2f();
    private static final Matrix3x2f softShadowMatrix = new Matrix3x2f();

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
    /** 音效触发来源：群系音效不抢播；维度/领域/预览直接打断当前音效并立刻播放新音效。 */
    private enum SoundKind { BIOME, DIMENSION, DOMAIN, PREVIEW }

    private static final long SOUND_POLL_MS = 50L;
    private static final Object SOUND_SOURCE_LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicLong SOUND_TOKEN_SEQ =
            new java.util.concurrent.atomic.AtomicLong();

    /**
     * 当前占用"音效槽位"的请求 token；0=完全空闲。
     * 播放中、延迟等待、后台解码等待都算占用。
     */
    private static volatile long soundActiveToken = 0L;
    /** 当前真正在 OpenAL 播放的请求 token；0=没有在播。 */
    private static volatile long soundPlayingToken = 0L;
    /** 当前正在播放的 OpenAL source，供打断时立即停止（受 SOUND_SOURCE_LOCK 保护）。 */
    private static volatile int soundPlayingSourceId = 0;

    private static final class SoundRequest {
        final long token;
        final SoundKind kind;
        final java.io.File soundFile;
        final String cacheKey;
        final float volume;
        final float gameVolume;
        final long delayMs;
        final Runnable onComplete;

        SoundRequest(long token, SoundKind kind, java.io.File soundFile, float volume,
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

    /** 是否当前有自定义音效占用（播放/淡出/待播/延迟/解码等待）。 */
    public static boolean isCustomSoundActive() {
        return soundActiveToken != 0L;
    }

    public static void markConfigDirty() {
        configValuesNeedUpdate = true;
        DIMENSION_BACKGROUND_CONFIG_CACHE.clear();
        DIMENSION_SOUND_CONFIG_CACHE.clear();
        DIMENSION_DISPLAY_CONFIG_CACHE.clear();
    }

    /**
     * 批量清空背景纹理缓存：先逐个销毁 GL 纹理，再清空缓存表。
     * 直接 clear() 只清 Map、不调用 destroyTexture，已上传的纹理仍会占着显存。
     * 只应在客户端主线程调用（退出世界 / 切换限制模式 / 资源库文件更新）。
     */
    private static void clearBackgroundTextureCache() {
        java.util.List<Identifier> toDestroy;
        synchronized (BACKGROUND_TEXTURE_CACHE) {
            toDestroy = new java.util.ArrayList<>(BACKGROUND_TEXTURE_CACHE.values());
            BACKGROUND_TEXTURE_CACHE.clear();
        }
        BACKGROUND_IMAGE_SIZE_CACHE.clear();
        for (Identifier id : toDestroy) {
            destroyTextureSafe(id);
            bgDestroyedCount++;
        }
    }

    /**
     * 清空背景图片 / 音效的内存缓存（资源库同名文件被替换、本地缓存失效后调用）。
     * 纹理与音频缓存以"逻辑名/文件路径"为键，文件内容换了但键不变 → 不清缓存会一直用旧内容，
     * 表现为"服务器换了同名库文件但游戏里还是旧图/旧音效"。
     */
    public static void clearMediaCaches() {
        clearBackgroundTextureCache();
        FAILED_BACKGROUND_IMAGES.clear();
        SOUND_DATA_CACHE.clear();
        FAILED_SOUND_FILES.clear();
    }

    public static void clearDimensionDisplayConfigCache() {
        DIMENSION_DISPLAY_CONFIG_CACHE.clear();
    }

    // ========== 预览动画相关 ==========
    public static boolean isPreviewingAnimation = false;
    public static long previewStartTime = 0;
    private static boolean previewLoop = false;
    // 领域预览模式：非 null 时预览该领域的 HUD（而非全局群系/维度 HUD）
    private static com.example.darksoulsstylepatch.domain.Domain previewDomain = null;

    // 显示条目
    private static class DisplayEntry {
        Text text;
        boolean isDebounceFinal;
        int delayTicks;
        long delayMs;

        public DisplayEntry(Text text, boolean isDebounceFinal, int delayTicks) {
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
        HudRenderCallback.EVENT.register((context, tickCounterObj) -> {
            if (configValuesNeedUpdate) {
                updateAllConfigValues();
                configValuesNeedUpdate = false;
            }
            if (!isPreviewingAnimation) {
                float delta = getDeltaTime(tickCounterObj);
                render(context, delta);
            }
        });
        reloadCustomFont();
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

    /**
     * 本地资源上限（client-limits.json）变化时的统一失效处理：
     * - 背景：清失败标记并销毁已缓存纹理 → 下一帧按新上限重新校验/加载（调小立即失效、调大自动恢复）
     * - 字体：清失败记忆与冷却、把旧字体渲染器放入安全点待释放列表并重置加载状态 → 下一帧重新校验
     * 只在版本号真正变化时执行；平时每 tick 只是一次版本比较（底层文件检查≤1秒/次）。
     */
    private static void checkResourceLimitsChanged() {
        long version = com.example.darksoulsstylepatch.config.ResourceValidator.getLimitsVersion();
        if (version == lastResourceLimitsVersion) return;
        lastResourceLimitsVersion = version;
        if (version <= 1L) {
            // 第一次记录基线（启动/首次读取时缓存还是空的），不需要做失效动作
            return;
        }

        // 背景：失败标记 + 已上传纹理都作废，重新按新上限校验
        try {
            FAILED_BACKGROUND_IMAGES.clear();
            clearBackgroundTextureCache();
        } catch (Exception ignored) {
        }

        // 字体：清失败记忆/冷却，旧渲染器统一走安全点释放，并重置当前加载状态
        try {
            synchronized (WARNED_MISSING_FONTS) {
                WARNED_MISSING_FONTS.clear();
            }
            FONT_MISS_COOLDOWN.clear();
            LAST_FONT_RENDERER.clear();
            java.util.List<FontRenderer> toRetire = new java.util.ArrayList<>();
            synchronized (FONT_CACHE) {
                for (FontRenderer fr : FONT_CACHE.values()) {
                    if (fr != null) toRetire.add(fr);
                }
                FONT_CACHE.clear();
            }
            if (customFontRenderer != null) {
                toRetire.add(customFontRenderer);
                customFontRenderer = null;
            }
            synchronized (PENDING_FONT_DISPOSE) {
                for (FontRenderer fr : toRetire) {
                    if (fr != null && !PENDING_FONT_DISPOSE.contains(fr)) {
                        PENDING_FONT_DISPOSE.add(fr);
                    }
                }
            }
            invalidateFontState();
        } catch (Exception ignored) {
        }
    }

    // 游戏刻更新（两个模块都更新）
    public static void tick() {
        // 本地资源上限配置改过 → 失效旧缓存/字体失败记忆（只在变化时真正执行，平时仅比较版本号）
        try {
            checkResourceLimitsChanged();
        } catch (Exception ignored) {
        }
        // 安全点：统一释放已退役的字体渲染器（淘汰时不当场释放，避免"用已释放的 native 内存"）
        try {
            drainPendingFontDispose();
        } catch (Exception ignored) {
        }
        // 领域音效：后台解码完成的，在主线程播放
        try {
            tickPendingSounds();
        } catch (Exception ignored) {
        }
        // 每 30 秒打一次内存/纹理统计（看有没有释放）
        try {
            logMemoryStats();
        } catch (Exception ignored) {
        }
        // 领域预览动画"等贴图"：贴图到位（或等待超时）→ 自动开始播放（避免先用默认字体播一遍）
        if (pendingDomainPreview != null) {
            com.example.darksoulsstylepatch.domain.Domain pd = pendingDomainPreview;
            boolean ready = com.example.darksoulsstylepatch.domain.client.DomainHudManager.hasDomainTexture(pd);
            if (ready || System.currentTimeMillis() - pendingDomainPreviewSince > PENDING_DOMAIN_PREVIEW_TIMEOUT_MS) {
                Runnable cb = pendingDomainPreviewCallback;
                pendingDomainPreview = null;
                pendingDomainPreviewCallback = null;
                // 不播全局群系音效（领域不与全局参杂）：领域预览动画只播**该领域当前选择的音效**
                startPreviewAnimation(cb, false, null);
                previewDomain = pd;
                playDomainPreviewSound(pd);
            }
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
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.getWindow() != null) {
                cachedScreenCenterX = mc.getWindow().getScaledWidth() / 2;
                cachedScreenCenterY = mc.getWindow().getScaledHeight() / 2;
            }
            lastScreenResizeTime = currentTime;
        }
    }

    // ========== 群系显示方法 ==========
    public static void showBiome(Text text, boolean isDebounceFinal) {
        // 常显模式：实时更新文字，不经过首次跳过/防抖/冷却/延迟
        if (isBiomeTextConstant()) {
            biomeConstantText = text;
            biomeQueue.clear();
            biomeFinalHudEntry = null;
            biomeHasFinalHudWaiting = false;
            biomeCurrentEntry = null;
            return;
        }
        if (biomeSkipFirstDisplay && !isDebounceFinal) {
            biomeSkipFirstDisplay = false;
            return;
        }
        if (isDebounceFinal) {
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

    public static void showBiome(Text text) {
        showBiome(text, false);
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

    // 当前维度文字常驻（按当前维度配置判断）
    public static boolean isDimensionTextConstant() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return false;
        ModConfig.DimensionDisplayConfig c = getDimensionDisplayConfig(mc.world.getRegistryKey().getValue().toString());
        return isConstantDisplay(c.fadeInStage, c.stayStage, c.fadeOutStage);
    }

    // 群系背景常驻
    public static boolean isBiomeBackgroundConstant() {
        ModConfig.BiomeBackgroundConfig c = ModConfig.backgroundDisplayConfig.biomeBackground;
        return isConstantDisplay(c.fadeInStage, c.stayStage, c.fadeOutStage);
    }

    // 当前维度背景常驻（按当前维度配置判断）
    public static boolean isDimensionBackgroundConstant() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return false;
        ModConfig.DimensionBackgroundConfig c = getDimensionBackgroundConfig(mc.world.getRegistryKey().getValue().toString());
        return isConstantDisplay(c.fadeInStage, c.stayStage, c.fadeOutStage);
    }

    // 群系模块整体常驻（文字或背景任一常驻）
    private static boolean isBiomeConstant() {
        return isBiomeTextConstant() || isBiomeBackgroundConstant();
    }

    public static void showBiomeFinalHud(Text text) {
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
    public static void showDimension(Text text, boolean isDebounceFinal) {
        // 常显模式：实时更新文字，不经过首次跳过/防抖/冷却/延迟
        if (isDimensionTextConstant()) {
            boolean changed = dimensionConstantText == null || !dimensionConstantText.getString().equals(text.getString());
            dimensionConstantText = text;
            dimensionQueue.clear();
            dimensionFinalHudEntry = null;
            dimensionHasFinalHudWaiting = false;
            dimensionCurrentEntry = null;
            if (changed) {
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc.world != null) {
                    playDimensionSound(mc.world.getRegistryKey().getValue().toString());
                }
            }
            return;
        }
        if (dimensionSkipFirstDisplay && !isDebounceFinal) {
            dimensionSkipFirstDisplay = false;
            return;
        }
        if (isDebounceFinal) {
            return;
        }
        int delayTicks = ModConfig.dimensionDisplayConfig.getDisplayDelayInTicks();
        dimensionQueue.add(new DisplayEntry(text, false, delayTicks));
    }

    public static void showDimension(Text text) {
        showDimension(text, false);
    }

    public static void showDimensionFinalHud(Text text) {
        if (isDimensionTextConstant()) {
            boolean changed = dimensionConstantText == null || !dimensionConstantText.getString().equals(text.getString());
            dimensionConstantText = text;
            dimensionQueue.clear();
            dimensionFinalHudEntry = null;
            dimensionHasFinalHudWaiting = false;
            dimensionCurrentEntry = null;
            if (changed) {
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc.world != null) {
                    playDimensionSound(mc.world.getRegistryKey().getValue().toString());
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
        }, com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                config.selectedSoundFromLibrary,
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND, config.selectedSound),
                "", SoundKind.BIOME);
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
        }, config.selectedSoundFromLibrary, "", SoundKind.DIMENSION);
    }

    // 预览音效播放（绕过冷却检查，不影响冷却状态）
    public static void playPreviewSound(boolean isBiome, String dimensionId) {
        if (isBiome) {
            ModConfig.BiomeSoundConfig config = ModConfig.soundDisplayConfig.biomeSound;
            if (config.selectedSound == null || config.selectedSound.isEmpty() || config.selectedSound.equals("无") || config.selectedSound.equals("空")) {
                return;
            }
            playSound(config.selectedSound, config.volume, config.delay, null,
                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                            config.selectedSoundFromLibrary,
                            com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND, config.selectedSound),
                    "", SoundKind.PREVIEW);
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
            playSound(config.selectedSound, config.volume, config.delay, null, config.selectedSoundFromLibrary,
                    "", SoundKind.PREVIEW);
        }
    }

    /**
     * 预览音效播放（**按显式参数**：音效名/音量/延迟/来源；绕过冷却、不影响冷却状态）。
     * 供**领域**设置界面"预览动画"使用：播的必须是"当前界面 / 当前领域选择的音效"，
     * 而不是全局群系音效（领域参数不与全局参杂）。
     */
    public static void playPreviewSoundByName(String soundName, int volume, int delay, boolean fromLibrary) {
        if (soundName == null || soundName.isEmpty()
                || soundName.equals("无") || soundName.equals("空")) {
            return;
        }
        playSound(soundName, volume, delay, null, fromLibrary, "", SoundKind.PREVIEW);
    }

    /** 领域预览动画：播**该领域自己**当前选择的音效（未选/为空则不播，绝不回退全局群系音效）。 */
    private static void playDomainPreviewSound(com.example.darksoulsstylepatch.domain.Domain d) {
        if (d == null || d.soundConfig == null) return;
        ModConfig.BiomeSoundConfig sc = d.soundConfig;
        boolean fromLibrary = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                sc.selectedSoundFromLibrary,
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND, sc.selectedSound);
        playPreviewSoundByName(sc.selectedSound, sc.volume, sc.delay, fromLibrary);
    }

    /** 播放自定义 ogg 音效（领域 HUD 复用全局音效播放管线）。 */
    public static void playCustomSound(String soundName, int volume) {
        playCustomSound(soundName, volume, false);
    }

    /**
     * 播放自定义 ogg 音效（fromLibrary 区分同名资源库音效与本地音效）。
     * @return true=已启动播放（或已交给延迟线程）；false=本地还没有该音效文件（调用方可稍后重试）
     */
    public static boolean playCustomSound(String soundName, int volume, boolean fromLibrary) {
        return playCustomSound(soundName, volume, fromLibrary, "");
    }

    /** 播放自定义 ogg 音效（带上传者：同名共存时按 (名字+上传者) 解析文件）。 */
    public static boolean playCustomSound(String soundName, int volume, boolean fromLibrary, String owner) {
        return playCustomSound(soundName, volume, fromLibrary, owner, null);
    }

    /** 播放自定义 ogg 音效；onComplete 只在自然播完时触发（被打断/淡出/退出世界不触发）。 */
    public static boolean playCustomSound(String soundName, int volume, boolean fromLibrary, String owner,
                                          Runnable onComplete) {
        if (soundName == null || soundName.isEmpty()) return false;
        return playSound(soundName, volume, 0, onComplete, fromLibrary, owner, SoundKind.DOMAIN);
    }

    /** 退出世界/重置时：立即停止当前音效并清空所有音频状态（不留延迟/解码请求和冷却）。 */
    public static void stopAllCustomSounds() {
        long playing = soundPlayingToken;
        soundActiveToken = 0L;
        PENDING_SOUNDS.clear();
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

    /** 同上，带"上传者"（同名共存：按 (名字+上传者) 解析音效文件）+ 来源类型/打断规则。 */
    private static boolean playSound(String soundName, int volume, int delay, Runnable onComplete,
                                     boolean fromLibrary, String owner, SoundKind kind) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) {
            return false;
        }

        // 按"来源"解析音效文件（本地来源优先玩家自己文件；资源库来源优先缓存/下发文件），
        // 兼容"名字.ogg"与"名字__哈希.ogg"两种格式。
        // 资源库来源不回退玩家本地同名文件（否则本地文件会顶替资源库文件）。
        File soundFile = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findClientResource(
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND, soundName, fromLibrary, owner);
        if (soundFile == null && !fromLibrary) {
            File f = new File(mc.runDirectory, "config/better-biome-display/sounds/" + soundName + ".ogg");
            if (f.exists()) {
                soundFile = f;
            }
        }
        if (soundFile == null || !soundFile.exists()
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
            gameVolume = mc.options.getSoundVolume(SoundCategory.MASTER);
        }

        long token = SOUND_TOKEN_SEQ.incrementAndGet();
        long delayMs = Math.max(0, delay) * 100L;
        SoundRequest req = new SoundRequest(token, kind, soundFile, volumeFloat, gameVolume, delayMs, onComplete);

        if (kind == SoundKind.BIOME || soundActiveToken == 0L) {
            soundActiveToken = token;
            startSoundRequest(req);
            return true;
        }

        // 打断类（维度/领域/预览）：直接停掉旧音效（不淡出、不等待），立刻启动新音效；
        // 旧请求即使还在延迟/解码等待也一并作废。
        long oldPlaying = soundPlayingToken;
        soundActiveToken = token;
        PENDING_SOUNDS.clear();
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
                MinecraftClient mc = MinecraftClient.getInstance();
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

    /**
     * 解码（OGG → PCM）在后台线程做；还没解码完时放入 PENDING_SOUNDS 等待（只是解码等待，不是播放队列）。
     */
    private static void beginDecodePlay(SoundRequest req) {
        if (soundActiveToken != req.token) return;
        // 缓存键用文件绝对路径：同名"资源库音效"与"本地音效"是不同文件，必须分开缓存，避免互相覆盖
        String soundName = req.cacheKey;
        if (FAILED_SOUND_FILES.contains(soundName)) {
            if (soundActiveToken == req.token) soundActiveToken = 0L;
            return;
        }

        // ① 已解码过 → 直接播
        AudioData cached = cachedSoundData(soundName);
        if (cached != null) {
            playPcmData(req, cached);
            return;
        }

        // ② 后台解码状态
        String key = "snd:" + soundName;
        Object st = com.example.darksoulsstylepatch.client.AsyncTextureDecode.poll(key);
        if (st == com.example.darksoulsstylepatch.client.AsyncTextureDecode.PENDING) {
            enqueuePendingSound(req);
            return;
        }
        if (st == com.example.darksoulsstylepatch.client.AsyncTextureDecode.FAILED) {
            FAILED_SOUND_FILES.add(soundName);
            if (soundActiveToken == req.token) soundActiveToken = 0L;
            return;
        }
        if (st != com.example.darksoulsstylepatch.client.AsyncTextureDecode.NOT_SUBMITTED) {
            AudioData data = (AudioData) st;
            SOUND_DATA_CACHE.put(soundName, new SoftReference<>(data));
            playPcmData(req, data);
            return;
        }

        // ③ 第一次 → 提交后台，并等待解完
        com.example.darksoulsstylepatch.client.AsyncTextureDecode.submit(key,
                () -> loadOggAsPcm(req.soundFile, soundName));
        enqueuePendingSound(req);
    }

    /** 从缓存取已解码的音效（软引用可能已被 GC）。 */
    private static AudioData cachedSoundData(String soundName) {
        SoftReference<AudioData> ref = SOUND_DATA_CACHE.get(soundName);
        return ref == null ? null : ref.get();
    }

    // ===== 待播放（仅后台还在解码时的等待列表，不是播放队列；被取代的旧请求会被直接清掉） =====
    private static final java.util.List<PendingSound> PENDING_SOUNDS = new java.util.ArrayList<>();

    private static final class PendingSound {
        final SoundRequest request;
        final long startMs;

        PendingSound(SoundRequest req) {
            this.request = req;
            this.startMs = System.currentTimeMillis();
        }
    }

    private static void enqueuePendingSound(SoundRequest req) {
        for (PendingSound p : PENDING_SOUNDS) {
            if (p.request.token == req.token) return;   // 同一个请求不重复排队
        }
        PENDING_SOUNDS.add(new PendingSound(req));
    }

    /** 每 tick（主线程）检查后台解码完成的音效并播放；超过 3 秒没解完就放弃。 */
    public static void tickPendingSounds() {
        if (PENDING_SOUNDS.isEmpty()) return;
        java.util.Iterator<PendingSound> it = PENDING_SOUNDS.iterator();
        while (it.hasNext()) {
            PendingSound p = it.next();
            SoundRequest req = p.request;
            if (soundActiveToken != req.token) {
                it.remove();
                continue;
            }
            Object st = com.example.darksoulsstylepatch.client.AsyncTextureDecode.poll("snd:" + req.cacheKey);
            if (st == com.example.darksoulsstylepatch.client.AsyncTextureDecode.PENDING) {
                if (System.currentTimeMillis() - p.startMs > 3000L) {
                    it.remove();
                    if (soundActiveToken == req.token) soundActiveToken = 0L;
                }
                continue;
            }
            it.remove();
            if (st == com.example.darksoulsstylepatch.client.AsyncTextureDecode.FAILED) {
                FAILED_SOUND_FILES.add(req.cacheKey);
                if (soundActiveToken == req.token) soundActiveToken = 0L;
                continue;
            }
            if (st != com.example.darksoulsstylepatch.client.AsyncTextureDecode.NOT_SUBMITTED) {
                AudioData data = (AudioData) st;
                SOUND_DATA_CACHE.put(req.cacheKey, new SoftReference<>(data));
                playPcmData(req, data);
            }
        }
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
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc != null) {
                    mc.execute(() -> onSoundPlaybackThreadDone(myToken, natural, cb));
                }
            } catch (Exception e) {
                System.err.println("[BBD] 播放PCM数据失败: " + e.getMessage());
                e.printStackTrace();
                MinecraftClient mc = MinecraftClient.getInstance();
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
    public static void show(Text text, boolean isDebounceFinal) {
        showBiome(text, isDebounceFinal);
    }

    public static void show(Text text) {
        showBiome(text);
    }

    public static void showFinalHud(Text text) {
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

        // 领域音效冷却（与全局音效冷却同一重置时机）
        com.example.darksoulsstylepatch.domain.client.DomainHudManager.resetSoundCooldowns();
        // 打断领域 HUD 播放（与全局清空当前条目逻辑一致）
        com.example.darksoulsstylepatch.domain.client.DomainHudManager.resetDisplayState();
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
        biomeConstantText = null;
        biomeBackgroundConstantActive = false;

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
        dimensionConstantText = null;
        dimensionBackgroundConstantActive = false;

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

        // 通用
        isInSettingsScreen = false;
        // 当前正在使用的字体渲染器不能当场 close（可能还在渲染流程里）：
        // 先记下来，clearFontCache 关闭其他渲染器后，把它交给下一 tick 的安全点统一释放。
        FontRenderer currentFontRenderer = customFontRenderer;
        clearFontCache();
        if (currentFontRenderer != null) {
            synchronized (PENDING_FONT_DISPOSE) {
                if (!PENDING_FONT_DISPOSE.contains(currentFontRenderer)) {
                    PENDING_FONT_DISPOSE.add(currentFontRenderer);
                }
            }
        }
        LAST_FONT_RENDERER.clear();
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

        // 退出世界：立刻停止并清空所有音效状态（当前播放/待播/延迟/解码等待/冷却全部清掉）
        stopAllCustomSounds();
        // 退出世界：彻底清空领域 HUD 状态（含音效冷却、播放记录）
        com.example.darksoulsstylepatch.domain.client.DomainHudManager.resetAll();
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

        // 打断领域 HUD 播放（打开任意设置界面时，领域 HUD 与全局 HUD 一并暂停重置）
        com.example.darksoulsstylepatch.domain.client.DomainHudManager.resetDisplayState();
    }

    // ========== 核心渲染逻辑（四个模块按层级渲染） ==========
    private static void render(DrawContext context, float delta) {
        if (isInSettingsScreen) {
            return;
        }

        // 领域内：全局群系/维度 HUD 让位给领域 HUD。
        // 例外：任一模组为常驻显示（三阶段全100%）时，常驻模块与领域 HUD 同时显示
        //（群系常驻进领域同时显示、维度+领域可同时常驻；非常驻模块在领域内不渲染）。
        if (com.example.darksoulsstylepatch.domain.client.DomainHudManager.isInDomain()
                && !isBiomeTextConstant() && !isDimensionTextConstant()
                && !isBiomeBackgroundConstant() && !isDimensionBackgroundConstant()) {
            return;
        }

        if (ModConfig.hideHudOnF1 && MinecraftClient.getInstance().options.hudHidden) {
            return;
        }

        int screenCenterX = cachedScreenCenterX;
        int screenCenterY = cachedScreenCenterY;

        if (screenCenterX == 0 || screenCenterY == 0) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.getWindow() != null) {
                screenCenterX = mc.getWindow().getScaledWidth() / 2;
                screenCenterY = mc.getWindow().getScaledHeight() / 2;
                cachedScreenCenterX = screenCenterX;
                cachedScreenCenterY = screenCenterY;
            } else {
                return;
            }
        }

        // ========== 1. 先渲染维度背景（最下层） ==========
        renderBackgroundLayer(context, screenCenterX, screenCenterY, true);

        // ========== 2. 再渲染维度文字HUD（下层） ==========
        // 常驻显示：维度三阶段全100%时，持续显示维度名（不播动画、不走队列）
        if (isDimensionTextConstant()) {
            dimensionQueue.clear();
            dimensionFinalHudEntry = null;
            dimensionHasFinalHudWaiting = false;
            dimensionCurrentEntry = null;
            if (dimensionConstantText == null) {
                dimensionConstantText = getCurrentDimensionText(); // 首次初始化
            }
            if (dimensionConstantText != null) {
                MinecraftClient mc = MinecraftClient.getInstance();
                String currentDimensionId = mc.world != null ? mc.world.getRegistryKey().getValue().toString() : "";
                ModConfig.DimensionDisplayConfig constantDimConfig = getDimensionDisplayConfig(currentDimensionId);
                renderRealModuleHUD(context, screenCenterX, screenCenterY,
                        dimensionConstantText, false, 0,
                        0, Long.MAX_VALUE, 0, Long.MAX_VALUE,
                        constantDimConfig, true);
            }
            // 常驻显示时不播维度音效、不走动画队列（维度变更音效在 showDimension 常显分支处理）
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
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc.world != null) {
                        playDimensionSound(mc.world.getRegistryKey().getValue().toString());
                    }
                }

                MinecraftClient mc = MinecraftClient.getInstance();
                String currentDimensionId = mc.world != null ? mc.world.getRegistryKey().getValue().toString() : "";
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
        // 常驻显示：群系三阶段全100%时，持续显示群系名（不播动画、不走队列、不播音效）
        if (isBiomeTextConstant()) {
            biomeQueue.clear();
            biomeFinalHudEntry = null;
            biomeHasFinalHudWaiting = false;
            biomeCurrentEntry = null;
            if (biomeConstantText == null) {
                biomeConstantText = getCurrentBiomeText(); // 首次初始化
            }
            if (biomeConstantText != null) {
                renderRealModuleHUD(context, screenCenterX, screenCenterY,
                        biomeConstantText, false, 0,
                        0, Long.MAX_VALUE, 0, Long.MAX_VALUE,
                        ModConfig.biomeDisplayConfig, true);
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

    private static void renderBackgroundLayer(DrawContext context, int screenCenterX, int screenCenterY, boolean isDimension) {
        if (isDimension) {
            if (isDimensionBackgroundConstant()) {
                dimensionBackgroundConstantActive = true; // 常显配置存在即自动激活，设置界面重置后也能立即恢复
                dimensionBackgroundQueue.clear();
                dimensionBackgroundFinalHudEntry = null;
                dimensionBackgroundHasFinalHudWaiting = false;
                dimensionBackgroundCurrentEntry = null;
                if (dimensionBackgroundConstantActive) {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    String dimId = mc.world != null ? mc.world.getRegistryKey().getValue().toString() : "";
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
    public static boolean renderRealBackgroundHUD(DrawContext context, int screenCenterX, int screenCenterY,
                                                    Object configObj, long elapsedMs,
                                                    long fadeInMs, long stayMs, long fadeOutMs, long totalMs) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            if (!isPreviewingAnimation) return true;
        }

        int baseX, baseY;
        String selectedImage;
        boolean fromLibrary;
        String uploader;
        ModConfig.Stage fadeInStage, stayStage, fadeOutStage;

        if (configObj instanceof ModConfig.BiomeBackgroundConfig) {
            ModConfig.BiomeBackgroundConfig config = (ModConfig.BiomeBackgroundConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            fromLibrary = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                    config.selectedImageFromLibrary,
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND,
                    config.selectedImage);
            uploader = config.imageUploader == null ? "" : config.imageUploader;
            fadeInStage = config.fadeInStage;
            stayStage = config.stayStage;
            fadeOutStage = config.fadeOutStage;
        } else {
            ModConfig.DimensionBackgroundConfig config = (ModConfig.DimensionBackgroundConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            fromLibrary = config.selectedImageFromLibrary;
            uploader = config.imageUploader == null ? "" : config.imageUploader;
            fadeInStage = config.fadeInStage;
            stayStage = config.stayStage;
            fadeOutStage = config.fadeOutStage;
        }

        if ("空".equals(selectedImage) || selectedImage == null || selectedImage.isEmpty()) {
            return false;
        }

        float alpha;
        boolean isFinished = false;

        ModConfig.Stage fromStage;
        ModConfig.Stage toStage;
        float progress = 0.0f;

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

        FloatStage currentStage = interpolateFloatStage(fromStage, toStage, progress);

        float renderX = (float) screenCenterX + baseX + currentStage.x;
        float renderY = (float) screenCenterY + baseY + currentStage.y;

        float scaleX = Math.max(0.01f, currentStage.scaleX / 100.0f);
        float scaleY = Math.max(0.01f, currentStage.scaleY / 100.0f);

        alpha = currentStage.opacity / 100.0f;

        Identifier textureId = getBackgroundTexture(selectedImage, fromLibrary, uploader);
        if (textureId == null) {
            return false;
        }

        String bgCacheKey = backgroundCacheKey(selectedImage, fromLibrary, uploader);
        int imageWidth, imageHeight;
        int[] cachedSize = BACKGROUND_IMAGE_SIZE_CACHE.get(bgCacheKey);
        if (cachedSize != null) {
            imageWidth = cachedSize[0];
            imageHeight = cachedSize[1];
        } else {
            try {
                var textureManager = mc.getTextureManager();
                var texture = textureManager.getTexture(textureId);
                if (texture instanceof net.minecraft.client.texture.NativeImageBackedTexture) {
                    net.minecraft.client.texture.NativeImage image = ((net.minecraft.client.texture.NativeImageBackedTexture) texture).getImage();
                    if (image != null) {
                        imageWidth = image.getWidth();
                        imageHeight = image.getHeight();
                        BACKGROUND_IMAGE_SIZE_CACHE.put(bgCacheKey, new int[]{imageWidth, imageHeight});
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

        tempMatrix.set(context.getMatrices());
        context.getMatrices().translate(renderX, renderY);
        context.getMatrices().scale(scaleX, scaleY);
        context.getMatrices().translate(-renderX, -renderY);

        context.drawTexture(
                net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED,
                textureId,
                (int) Math.floor(drawLeft),
                (int) Math.floor(drawTop),
                0, 0,
                imageWidth, imageHeight,
                imageWidth, imageHeight,
                color
        );

        context.getMatrices().set(tempMatrix);

        return isFinished;
    }

    /**
     * 后台线程：读文件 → 解码 PNG → 缩放，产出可以直接上传的像素数据。
     * 全程不碰 GL / MinecraftClient，所以可以安全地在别的线程跑。
     *
     * @return NativeImage；null = 解码失败
     */
    private static net.minecraft.client.texture.NativeImage decodeBackgroundImage(File file) {
        try (java.io.InputStream in = new FileInputStream(file)) {
            java.awt.image.BufferedImage buf = javax.imageio.ImageIO.read(in);
            if (buf == null) return null;
            int bw = buf.getWidth(), bh = buf.getHeight();
            if (bw <= 0 || bh <= 0) return null;
            net.minecraft.client.texture.NativeImage image = new net.minecraft.client.texture.NativeImage(
                    net.minecraft.client.texture.NativeImage.Format.RGBA, bw, bh, false);
            int[] row = new int[bw];
            for (int y = 0; y < bh; y++) {
                buf.getRGB(0, y, bw, 1, row, 0, bw);
                for (int x = 0; x < bw; x++) {
                    int argb = row[x];
                    int a = (argb >>> 24) & 0xFF;
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    // NativeImage 的颜色是 ABGR 打包
                    image.setColor(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                }
            }
            int maxSize = 2048;
            if (image.getWidth() > maxSize || image.getHeight() > maxSize) {
                image = scaleImage(image, maxSize, maxSize);
            }
            return image;
        } catch (Exception e) {
            return null;
        }
    }

    /** 主线程：把后台解好的像素上传成纹理并缓存。 */
    private static Identifier uploadBackgroundTexture(String cacheKey,
                                                     net.minecraft.client.texture.NativeImage image) {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            String safePath = generateSafePath(cacheKey);
            Supplier<String> nameSupplier = () -> "better-biome-display:background/" + safePath;
            net.minecraft.client.texture.NativeImageBackedTexture texture =
                    new net.minecraft.client.texture.NativeImageBackedTexture(nameSupplier, image);
            Identifier textureId = Identifier.of("better-biome-display", "background/" + safePath);
            mc.getTextureManager().registerTexture(textureId, texture);
            texture.upload();
            BACKGROUND_TEXTURE_CACHE.put(cacheKey, textureId);
            BACKGROUND_IMAGE_SIZE_CACHE.put(cacheKey, new int[]{image.getWidth(), image.getHeight()});
            bgLoadedCount++;
            return textureId;
        } catch (Exception e) {
            FAILED_BACKGROUND_IMAGES.add(cacheKey);
            return null;
        }
    }

    // 获取背景图片纹理（带缓存）
    public static Identifier getBackgroundTexture(String imageName) {
        return getBackgroundTexture(imageName, false);
    }

    /**
     * 获取背景图片纹理（按来源区分：同名"资源库图片"与"本地图片"各自缓存、互不覆盖）。
     * fromLibrary=true 时优先取资源库文件（缓存/下发），false 时优先取玩家本地文件。
     */
    public static Identifier getBackgroundTexture(String imageName, boolean fromLibrary) {
        return getBackgroundTexture(imageName, fromLibrary, "");
    }

    /** 同上，带"上传者"（同名共存：本地来源按 (名字+上传者) 解析缓存文件与请求）。 */
    public static Identifier getBackgroundTexture(String imageName, boolean fromLibrary, String owner) {
        if ("空".equals(imageName) || imageName == null || imageName.isEmpty()) {
            return null;
        }

        if ("默认".equals(imageName)) {
            return null;
        }

        // 缓存键按来源 + 上传者区分，避免同名"资源库/本地/不同玩家"的图片互相覆盖
        final String cacheKey = backgroundCacheKey(imageName, fromLibrary, owner);
        if (FAILED_BACKGROUND_IMAGES.contains(cacheKey)) {
            return null;
        }

        if (BACKGROUND_TEXTURE_CACHE.containsKey(cacheKey)) {
            return BACKGROUND_TEXTURE_CACHE.get(cacheKey);
        }

        // ===== 后台解码结果 =====
        // 解码（读文件 + 解压 + 缩放）在后台线程，这里只等它好、然后上传。
        Object decodeState = AsyncTextureDecode.poll("bg:" + cacheKey);
        if (decodeState == AsyncTextureDecode.PENDING) {
            return null;   // 还在解，这一帧先不显示
        }
        if (decodeState == AsyncTextureDecode.FAILED) {
            FAILED_BACKGROUND_IMAGES.add(cacheKey);
            return null;
        }
        if (decodeState != AsyncTextureDecode.NOT_SUBMITTED) {
            // 解好了 → 主线程上传（几毫秒）
            return uploadBackgroundTexture(cacheKey,
                    (net.minecraft.client.texture.NativeImage) decodeState);
        }

        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            // 按来源解析（本地来源优先玩家自己文件；资源库来源优先缓存/下发文件）
            File imageFile = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findClientResource(
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND, imageName, fromLibrary, owner);
            if (imageFile == null) {
                File imageFolder = new File(mc.runDirectory, "config/better-biome-display/backgrounds/");
                File f = new File(imageFolder, imageName + ".png");
                if (f.exists()) {
                    imageFile = f;
                }
            }

            if (imageFile == null || !imageFile.exists()) {
                // 文件还没到位（资源库文件正在下发 / 旧缓存刚被清理等待重下）→ 只是暂时没有，
                // 不做"永久失败"标记，否则本次游戏内该图片会一直被判定为失败、再也不会显示
                return null;
            }

            if (imageFile.length() > com.example.darksoulsstylepatch.config.ResourceValidator.getMaxLocalImageBytes()) {
                FAILED_BACKGROUND_IMAGES.add(cacheKey);
                return null;
            }

            // PNG 炸弹防护：上面的文件大小只限制"压缩后"大小，一张几 KB 的 PNG 可以解压成几万×几万，
            // 解码前先读头部宽高，像素数超限直接拒绝（否则 NativeImage.read 会先申请几 GB 内存 → OOM 崩客户端）
            int[] pngSize = readPngSize(imageFile);
            if (pngSize != null) {
                long pixels = (long) pngSize[0] * (long) pngSize[1];
                if (pngSize[0] <= 0 || pngSize[1] <= 0
                        || pixels > com.example.darksoulsstylepatch.config.ResourceValidator.getMaxLocalImagePixels()) {
                    System.err.println("[BBD] 背景图片尺寸过大，已拒绝：" + imageName
                            + " " + pngSize[0] + "x" + pngSize[1]);
                    FAILED_BACKGROUND_IMAGES.add(cacheKey);
                    return null;
                }
            }

            // 解码 + 缩放挪到**后台线程**（主线程只负责上传纹理，通常几毫秒）。
            // 这一帧还没解好 → 返回 null（调用方按"暂时没有"处理，下一帧再取）。
            final File fileToDecode = imageFile;
            AsyncTextureDecode.submit("bg:" + cacheKey,
                    () -> decodeBackgroundImage(fileToDecode));
            return null;
        } catch (Exception e) {
            FAILED_BACKGROUND_IMAGES.add(cacheKey);
            return null;
        }
    }

    /**
     * 进世界**瞬间**预热：不依赖领域数据，直接从本地缓存目录找一个 png，
     * 走一遍"读文件 → 解压 → 注册纹理 → upload"。
     *
     * 第一次约 150~170ms（背景图就是这样），之后任何图片都是毫秒级。
     * 找不到 png 就跳过（不生成假文件，避免往玩家目录里塞垃圾）。
     */
    public static void warmUpImagePathNow() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null) return;
            File png = findWarmupImage(mc);
            if (png == null) return;
            long t0 = System.nanoTime();
            net.minecraft.client.texture.NativeImage image;
            try (java.io.FileInputStream in = new java.io.FileInputStream(png)) {
                image = net.minecraft.client.texture.NativeImage.read(in);
            }
            if (image == null) return;
            net.minecraft.client.texture.NativeImageBackedTexture tex =
                    new net.minecraft.client.texture.NativeImageBackedTexture(() -> "bbd-warmup-probe", image);
            Identifier id = Identifier.of("better-biome-display", "warmup_probe");
            mc.getTextureManager().registerTexture(id, tex);
            tex.upload();
            mc.getTextureManager().destroyTexture(id);
            com.example.darksoulsstylepatch.util.BbdLog.timeIfSlow("进世界预热图片解码", t0, 1);
            com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 进世界预热图片: " + png.getName());
        } catch (Exception e) {
            com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 进世界预热图片失败: " + e.getMessage());
        }
    }

    /** 找一个本地已有的 png：优先玩家背景目录，其次各服务器缓存目录。 */
    private static File findWarmupImage(MinecraftClient mc) {
        File bg = new File(mc.runDirectory, "config/better-biome-display/backgrounds/");
        File f = firstFileWithExt(bg, ".png");
        if (f != null) return f;
        File cache = new File(mc.runDirectory, "config/better-biome-display/cache/");
        File[] dirs = cache.listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (d == null || !d.isDirectory()) continue;
                f = firstFileWithExt(new File(d, "backgrounds"), ".png");
                if (f != null) return f;
                f = firstFileWithExt(new File(d, "fonts"), ".png");
                if (f != null) return f;
            }
        }
        return null;
    }

    private static File firstFileWithExt(File dir, String ext) {
        if (dir == null || !dir.isDirectory()) return null;
        File[] fs = dir.listFiles();
        if (fs == null) return null;
        for (File f : fs) {
            if (f.isFile() && f.getName().toLowerCase().endsWith(ext)) return f;
        }
        return null;
    }

    /** 进世界瞬间预热音效：从本地音效目录找一个 ogg 解码成 PCM（不播放）。 */
    public static void warmUpSoundPathNow() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null) return;
            File ogg = firstFileWithExt(
                    new File(mc.runDirectory, "config/better-biome-display/sounds/"), ".ogg");
            if (ogg == null) {
                File cache = new File(mc.runDirectory, "config/better-biome-display/cache/");
                File[] dirs = cache.listFiles();
                if (dirs != null) {
                    for (File d : dirs) {
                        if (d == null || !d.isDirectory()) continue;
                        ogg = firstFileWithExt(new File(d, "sounds"), ".ogg");
                        if (ogg != null) break;
                    }
                }
            }
            if (ogg == null) return;
            long t0 = System.nanoTime();
            loadOggAsPcm(ogg, ogg.getAbsolutePath());
            com.example.darksoulsstylepatch.util.BbdLog.timeIfSlow("进世界预热音效解码", t0, 1);
            com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 进世界预热音效: " + ogg.getName());
        } catch (Exception e) {
            com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 进世界预热音效失败: " + e.getMessage());
        }
    }

    /**
     * 进世界预热：**各解码一个**背景图和一个音效，把这两条代码路径走热。
     *
     * 和贴图预热同理：卡的是"第一次读文件 + 解码 + 上传"，不是文件本身。
     * 只找"本地已有文件"的，找不到就跳过（不记失败标记，避免影响后续正常加载）。
     */
    public static void warmUpMediaPaths() {
        // ① 背景图：解码 + 上传纹理
        try {
            for (com.example.darksoulsstylepatch.domain.Domain d
                    : com.example.darksoulsstylepatch.domain.client.DomainManager.getAll()) {
                if (d == null || d.backgroundConfig == null) continue;
                String img = d.backgroundConfig.selectedImage;
                if (img == null || img.isEmpty() || "空".equals(img) || "默认".equals(img)) continue;
                boolean fromLib = Boolean.TRUE.equals(d.backgroundConfig.selectedImageFromLibrary);
                String owner = d.backgroundConfig.imageUploader == null ? "" : d.backgroundConfig.imageUploader;
                long t0 = System.nanoTime();
                net.minecraft.util.Identifier id = getBackgroundTexture(img, fromLib, owner);
                if (id != null) {
                    com.example.darksoulsstylepatch.util.BbdLog.timeIfSlow("预热背景解码", t0, 1);
                    com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 预热领域背景: name=" + img);
                    break;
                }
            }
        } catch (Exception ignored) {
        }

        // ② 音效：OGG 解码成 PCM（只解码，不播放）
        try {
            for (com.example.darksoulsstylepatch.domain.Domain d
                    : com.example.darksoulsstylepatch.domain.client.DomainManager.getAll()) {
                if (d == null || d.soundConfig == null) continue;
                String snd = d.soundConfig.selectedSound;
                if (snd == null || snd.isEmpty() || "无".equals(snd)) continue;
                boolean fromLib = Boolean.TRUE.equals(d.soundConfig.selectedSoundFromLibrary);
                String owner = d.soundConfig.soundUploader == null ? "" : d.soundConfig.soundUploader;
                File f = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findClientResource(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND,
                        snd, fromLib, owner);
                if (f == null || !f.isFile()) continue;
                long t0 = System.nanoTime();
                loadOggAsPcm(f, f.getAbsolutePath());
                com.example.darksoulsstylepatch.util.BbdLog.timeIfSlow("预热音效解码", t0, 1);
                com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 预热领域音效: name=" + snd);
                break;
            }
        } catch (Exception ignored) {
        }
    }

    /** 背景纹理缓存的键：附带来源前缀，使同名资源库图片与本地图片分开缓存。 */
    public static String backgroundCacheKey(String imageName, boolean fromLibrary) {
        return backgroundCacheKey(imageName, fromLibrary, "");
    }

    /** 背景纹理缓存的键（含上传者：不同玩家的同名本地图片也分开缓存）。 */
    public static String backgroundCacheKey(String imageName, boolean fromLibrary, String owner) {
        String suffix = owner == null || owner.isEmpty() ? "" : "|" + owner;
        return (fromLibrary ? "lib:" : "local:") + imageName + suffix;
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

    private static java.lang.reflect.Method nativeImageGetColorMethod = null;
    
    private static net.minecraft.client.texture.NativeImage scaleImage(net.minecraft.client.texture.NativeImage image, int maxWidth, int maxHeight) {
        int originalWidth = image.getWidth();
        int originalHeight = image.getHeight();

        float scale = Math.min((float) maxWidth / originalWidth, (float) maxHeight / originalHeight);
        int newWidth = Math.max(1, (int) (originalWidth * scale));
        int newHeight = Math.max(1, (int) (originalHeight * scale));

        net.minecraft.client.texture.NativeImage scaledImage = new net.minecraft.client.texture.NativeImage(newWidth, newHeight, false);
        
        try {
            if (nativeImageGetColorMethod == null) {
                nativeImageGetColorMethod = net.minecraft.client.texture.NativeImage.class.getDeclaredMethod("getColor", int.class, int.class);
                nativeImageGetColorMethod.setAccessible(true);
            }
            
            for (int y = 0; y < newHeight; y++) {
                for (int x = 0; x < newWidth; x++) {
                    int srcX = (int) (x / scale);
                    int srcY = (int) (y / scale);
                    srcX = MathHelper.clamp(srcX, 0, originalWidth - 1);
                    srcY = MathHelper.clamp(srcY, 0, originalHeight - 1);
                    int color = (int) nativeImageGetColorMethod.invoke(image, srcX, srcY);
                    scaledImage.setColor(x, y, color);
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 图片缩放失败，使用原始图片：" + e.getMessage());
            return image;
        }

        return scaledImage;
    }

    // ========== 预览动画（同时播放四个模块） ==========
    public static void renderPreviewAnimationOnly(DrawContext context) {
        if (!isPreviewingAnimation) return;

        // 领域模式：预览当前领域的 HUD（背景 + 字体），而非全局群系/维度 HUD
        if (previewDomain != null) {
            renderDomainPreviewAnimationOnly(context);
            return;
        }

        int screenCenterX = cachedScreenCenterX;
        int screenCenterY = cachedScreenCenterY;
        
        if (screenCenterX == 0 || screenCenterY == 0) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.getWindow() != null) {
                screenCenterX = mc.getWindow().getScaledWidth() / 2;
                screenCenterY = mc.getWindow().getScaledHeight() / 2;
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
        MinecraftClient mc = MinecraftClient.getInstance();
        String previewDimensionId = mc.world != null ? mc.world.getRegistryKey().getValue().toString() : "";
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

    // ===== 领域预览动画：只渲染领域的背景 + 字体 HUD =====
    private static void renderDomainPreviewAnimationOnly(DrawContext context) {
        com.example.darksoulsstylepatch.domain.Domain d = previewDomain;
        if (d == null) return;

        int screenCenterX = cachedScreenCenterX;
        int screenCenterY = cachedScreenCenterY;
        if (screenCenterX == 0 || screenCenterY == 0) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.getWindow() != null) {
                screenCenterX = mc.getWindow().getScaledWidth() / 2;
                screenCenterY = mc.getWindow().getScaledHeight() / 2;
                cachedScreenCenterX = screenCenterX;
                cachedScreenCenterY = screenCenterY;
            } else {
                return;
            }
        }

        long currentTime = System.currentTimeMillis();
        long elapsedMs = currentTime - previewStartTime;

        // 领域背景三阶段时间
        ModConfig.BiomeBackgroundConfig bgCfg = d.backgroundConfig;
        ModConfig.BiomeDisplayConfig textCfg = d.textConfig;

        long bgFadeInMs = Math.max(2, bgCfg.getStageTimeInTicks(bgCfg.fadeInStage)) * 50L;
        long bgStayMs = Math.max(2, bgCfg.getStageTimeInTicks(bgCfg.stayStage)) * 50L;
        long bgFadeOutMs = Math.max(2, bgCfg.getStageTimeInTicks(bgCfg.fadeOutStage)) * 50L;
        long bgTotalMs = bgFadeInMs + bgStayMs + bgFadeOutMs;

        long textFadeInMs = Math.max(2, textCfg.getStageTimeInTicks(textCfg.fadeInStage)) * 50L;
        long textStayMs = Math.max(2, textCfg.getStageTimeInTicks(textCfg.stayStage)) * 50L;
        long textFadeOutMs = Math.max(2, textCfg.getStageTimeInTicks(textCfg.fadeOutStage)) * 50L;
        long textTotalMs = textFadeInMs + textStayMs + textFadeOutMs;

        long bgDelayMs = bgCfg.getDisplayDelayInTicks() * 50L;
        long textDelayMs = textCfg.getDisplayDelayInTicks() * 50L;

        long maxTotalMs = Math.max(bgTotalMs, textTotalMs);
        long maxDelayMs = Math.max(bgDelayMs, textDelayMs);

        if (elapsedMs > maxTotalMs + maxDelayMs) {
            isPreviewingAnimation = false;
            previewStartTime = 0;
            if (previewAnimationEndCallback != null) {
                previewAnimationEndCallback.run();
                previewAnimationEndCallback = null;
            }
            return;
        }

        // 领域背景
        long bgEffectiveMs = elapsedMs - bgDelayMs;
        if (bgEffectiveMs >= 0 && bgEffectiveMs <= bgTotalMs) {
            renderRealBackgroundHUD(context, screenCenterX, screenCenterY, bgCfg,
                    bgEffectiveMs, bgFadeInMs, bgStayMs, bgFadeOutMs, bgTotalMs);
        }

        // 领域字体 HUD（显示领域名）：**贴图优先**（与游戏内 HUD / 预览 HUD 完全同一套逻辑）
        long textEffectiveMs = elapsedMs - textDelayMs;
        if (textEffectiveMs >= 0 && textEffectiveMs <= textTotalMs) {
            String domainName = d.name == null || d.name.isEmpty() ? "(未命名)" : d.name;
            boolean drewTexture = com.example.darksoulsstylepatch.domain.client.DomainHudManager
                    .renderDomainNameTextureForPreview(context, screenCenterX, screenCenterY, d, domainName,
                            textCfg, textEffectiveMs, textFadeInMs, textStayMs, textFadeOutMs, textTotalMs);
            if (!drewTexture) {
                // 没有字体贴图 → 用**本地字体**逐字渲染（与设置界面预览 HUD 完全同一套）。
                // 关键：必须先按**该领域自己的字体**把字体加载好再画 —— 否则内部走的是"全局字体"
                // 的加载路径，限制模式下（库字体本地没有、非库字体是玩家本地的）就会什么都不画/显示不对。
                String fallbackFont = (textCfg != null && textCfg.selectedFont != null && !textCfg.selectedFont.isEmpty())
                        ? textCfg.selectedFont : "默认";
                try {
                    // 用"强制加载"：清掉该字体"本地没有"的记忆，确保本地字体文件真能被用上
                    forceReloadFont(fallbackFont, textCfg != null ? textCfg.getFontResolution() : 4);
                } catch (Exception ignored) {
                }
                renderRealModuleHUD(context, screenCenterX, screenCenterY,
                        Text.literal(domainName), false,
                        textEffectiveMs, textFadeInMs, textStayMs, textFadeOutMs, textTotalMs,
                        textCfg);
            }
        }
    }

    // 启动预览动画
    private static Runnable previewAnimationEndCallback;
    /** 领域预览动画"等贴图"状态：贴图还没到位时先记下，等它到了再播（与"进领域等资源就绪"同一套）。 */
    private static com.example.darksoulsstylepatch.domain.Domain pendingDomainPreview = null;
    private static Runnable pendingDomainPreviewCallback = null;
    private static long pendingDomainPreviewSince = 0L;
    /** 领域预览"等贴图"的最长等待（毫秒）：超时也放行，避免一直卡着不播。 */
    private static final long PENDING_DOMAIN_PREVIEW_TIMEOUT_MS = 10_000L;

    /** 领域版：预览指定领域的 HUD（字体贴图未到位时**等它到再播**，不会先用默认字体播一遍）。 */
    public static void startPreviewAnimation(Runnable endCallback, com.example.darksoulsstylepatch.domain.Domain domain) {
        // 规格四"用字体就现画"：领域字体不是"默认"、且当前参数对应的贴图还没到时 →
        // 先请服务端按当前（可能还没保存的）参数画一张，然后**等贴图到达再播放**。
        if (domain != null && domain.textConfig != null) {
            String font = domain.textConfig.selectedFont;
            boolean useCustomFont = font != null && !font.isEmpty() && !"默认".equals(font);
            // [限制模式 + 非库字体] 这种字体**服务端根本不会画**（限制模式只认资源库文件 ✗），
            // 所以不能"等贴图"（等不到 ✗）—— 改为直接用玩家本地字体文件逐字渲染 ✔。
            // 只用资源库字体时行为完全不变（照旧等贴图 ✔）。
            boolean localFontOnly = com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                    .isServerRestrictMode()
                    && !com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                            domain.textConfig.selectedFontFromLibrary,
                            com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT, font);
            if (useCustomFont && !localFontOnly
                    && !com.example.darksoulsstylepatch.domain.client.DomainHudManager.hasDomainTexture(domain)) {
                try {
                    com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendPreviewTextureRequest(domain);
                } catch (Exception ignored) {
                }
                pendingDomainPreview = domain;
                pendingDomainPreviewCallback = endCallback;
                pendingDomainPreviewSince = System.currentTimeMillis();
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc != null && mc.player != null) {
                    mc.player.sendMessage(Text.literal("领域字体贴图生成中，稍后自动播放预览…"), true);
                }
                return; // 不启动：等 tick 里检测到贴图到位后自动开始
            }
        }
        // 注意：startPreviewAnimation(3参) 内部会调用 stopPreviewAnimation()（会清空 previewDomain），
        // 所以必须在调用之后才设置 previewDomain，否则会被清空导致一直走全局预览分支。
        // 不播全局群系音效（领域不与全局参杂）：改播**该领域当前选择的音效**（含尚未保存的改动）
        startPreviewAnimation(endCallback, false, null);
        previewDomain = domain;
        playDomainPreviewSound(domain);
    }

    public static void startPreviewAnimation(Runnable endCallback) {
        previewDomain = null;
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
            // （以前这里调 playBiomeSound/playDimensionSound，群系音效遇到正在播就直接被忽略，
            //  导致全局预览动画不打断世界 HUD 长音效/上一次预览音效）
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
        previewDomain = null;
        // 取消/停止了就不要还留着"等贴图自动开播"的状态
        pendingDomainPreview = null;
        pendingDomainPreviewCallback = null;
    }

    // ========== 核心渲染方法（通用，支持群系和维度配置） ==========
    public static boolean renderRealModuleHUD(DrawContext context, int screenCenterX, int screenCenterY,
                                               Text displayText, boolean isDebounceFinal, long elapsedMs,
                                               long fadeInMs, long stayMs, long fadeOutMs, long totalMs,
                                               Object configObj) {
        return renderRealModuleHUD(context, screenCenterX, screenCenterY, displayText, isDebounceFinal,
                elapsedMs, fadeInMs, stayMs, fadeOutMs, totalMs, configObj, false);
    }

    /**
     * 渲染单个模块的 HUD。
     * persistent=true 时为常驻显示：固定用 stayStage（100%不透明度）渲染，永不结束（isFinished=false）。
     */
    public static boolean renderRealModuleHUD(DrawContext context, int screenCenterX, int screenCenterY,
                                               Text displayText, boolean isDebounceFinal, long elapsedMs,
                                               long fadeInMs, long stayMs, long fadeOutMs, long totalMs,
                                               Object configObj, boolean persistent) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return true;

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

        ModConfig.Stage fromStage;
        ModConfig.Stage toStage;
        float progress = 0.0f;

        // 常驻显示：固定在 stayStage（100% 不透明度），永不结束
        // 通过把时间参数设为极大值，使 elapsedMs 永远落在 stayStage 区间
        if (persistent) {
            fadeInMs = 0;
            stayMs = Long.MAX_VALUE;
            fadeOutMs = 0;
            totalMs = Long.MAX_VALUE;
            elapsedMs = 1;
        }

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

        FloatStage currentStage = interpolateFloatStage(fromStage, toStage, progress);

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
        if (customFontRenderer != null) {
            textWidth = customFontRenderer.getStringWidth(displayText.getString(), 1.0f);
            fontHeight = getCustomFontHeight();
        } else {
            TextRenderer defaultRenderer = MinecraftClient.getInstance().textRenderer;
            textWidth = defaultRenderer.getWidth(displayText);
            fontHeight = defaultRenderer.fontHeight;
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
        tempMatrix.set(context.getMatrices());
        context.getMatrices().translate(pivotX, pivotY);
        context.getMatrices().scale(totalScaleX, totalScaleY);
        context.getMatrices().translate(-pivotX, -pivotY);

        // 柔和阴影
        if (shadowEnabled && alphaInt > 0) {
            if (softShadowEnabled) {
                int softShadowAlphaInt = Math.max(0, Math.min(255, (int)(alphaInt * 0.25f)));
                int softShadowColor = (softShadowAlphaInt << 24) | 0x000000;
                softShadowMatrix.set(context.getMatrices());
                float softShadowOffsetX = (float) (shadowX + 1) / fontSizeScale / 2.0f;
                float softShadowOffsetY = (float) (shadowY + 1) / fontSizeScale / 2.0f;
                context.getMatrices().translate(softShadowOffsetX, softShadowOffsetY);
                drawTextWithFont(context, displayText, drawLeft, drawTop, softShadowColor, false, 0, 1.0f, selectedFont, fontResolution);
                context.getMatrices().set(softShadowMatrix);
            }

            // 普通阴影
            int shadowAlphaInt = Math.max(0, Math.min(255, (int)(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            shadowMatrix.set(context.getMatrices());
            float shadowOffsetX = (float) shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float) shadowY / fontSizeScale / 2.0f;
            context.getMatrices().translate(shadowOffsetX, shadowOffsetY);
            drawTextWithFont(context, displayText, drawLeft, drawTop, shadowColor, false, 0, 1.0f, selectedFont, fontResolution);
            context.getMatrices().set(shadowMatrix);
        }

        drawTextWithFont(context, displayText, drawLeft, drawTop, textColor, false, outlineWidth, fontSizeScale, selectedFont, fontResolution);

        // 恢复矩阵
        context.getMatrices().set(tempMatrix);

        return isFinished;
    }

    // ========== 字体相关方法（两个模块共享） ==========
    /** 上次尝试加载的字体名（仅用于状态记录；**已取消任何节流**）。 */
    private static String lastAttemptedFontName = null;

    private static void ensureFontLoaded() {
        if (customFontRenderer == null && !lazyLoadAttempted) {
            if (!"默认".equals(ModConfig.fontConfig.selectedFont)) {
                // 与无领域版一致：不做节流（节流会让"全局换字体"时字短暂消失）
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

        // "默认"必须**立刻**切回原版字体：否则会保留上一次加载的自定义字体
        // （表现：明明是默认字体的领域，却显示上一个领域用过的字体）
        if ("默认".equals(fontName)) {
            if (customFontRenderer != null || !"默认".equals(currentLoadedFont)) {
                customFontRenderer = null;
                currentLoadedFont = "默认";
                currentLoadedResolution = resolution;
                currentLoadedOutlineThickness = 0;
                lazyLoadAttempted = false;
            }
            return;
        }

        if (fontName.equals(currentLoadedFont)
                && resolution == currentLoadedResolution
                && maxOutlineThickness == currentLoadedOutlineThickness) {
            return; // 已经是这个字体；或上次加载失败已回退默认 → 无需重复加载
        }

        // **不做节流**：需要就重载（重载内部有 FONT_CACHE 缓存，已加载过的字体命中缓存、很快）。
        // 领域里"有字体贴图但本地没有字体文件"的情况由**调用方**处理（有贴图就不调用本方法），
        // 所以这里不会因为领域贴图而反复读盘/刷"字体文件不存在"。
        reloadCustomFont(fontName, resolution);
    }

    public static void invalidateFontState() {
        currentLoadedFont = null;
        currentLoadedResolution = 0;
        currentLoadedOutlineThickness = -1;
        lazyLoadAttempted = false;
        lastAttemptedFontName = null;
        WARNED_MISSING_FONTS.clear();
    }

    private static void drawTextWithFont(DrawContext context, Text text, float x, float y, int color) {
        drawTextWithFont(context, text, x, y, color, true, 0, 1.0f, ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
    }

    private static void drawTextWithFont(DrawContext context, Text text, float x, float y, int color, boolean centered) {
        drawTextWithFont(context, text, x, y, color, centered, 0, 1.0f, ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
    }

    private static void drawTextWithFont(DrawContext context, Text text, float x, float y, int color, boolean centered, int outlineWidth, float fontSizeScale) {
        drawTextWithFont(context, text, x, y, color, centered, outlineWidth, fontSizeScale, ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
    }

    private static void drawTextWithFont(DrawContext context, Text text, float x, float y, int color, boolean centered, int outlineWidth, float fontSizeScale, String fontName, int fontResolution) {
        String textStr = text.getString();
        TextRenderer defaultRenderer = MinecraftClient.getInstance().textRenderer;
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
            float textWidth = defaultRenderer.getWidth(text);
            float drawX = centered ? x - textWidth / 2 : x;
            context.drawText(defaultRenderer, text, (int) drawX, (int) y, color, false);
        }
    }

    // 公共字体方法（供设置界面调用）
    public static boolean hasCustomFont() {
        ensureFontLoaded();
        return customFontRenderer != null;
    }

    /** 纯检查：当前是否已加载自定义字体（不触发加载，避免全局字体被误切）。 */
    public static boolean isCustomFontRendererAvailable() {
        return customFontRenderer != null;
    }

    public static int getCustomFontStringWidth(String text, float extraScale) {
        ensureFontLoaded();
        return customFontRenderer != null ? Math.round(customFontRenderer.getStringWidth(text, extraScale)) : 0;
    }

    public static void drawCustomFontString(DrawContext context, String text, float x, float y, int color, float extraScale) {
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

    public static void drawCustomFontString(DrawContext context, String text, int x, int y, int color) {
        drawCustomFontString(context, text, x, y, color, 1.0f);
    }

    public static void drawCustomFontStringWithOutline(DrawContext context, String text, float x, float y, int color, float extraScale) {
        ensureFontLoaded();
        if (customFontRenderer != null) {
            customFontRenderer.drawStringWithOutline(context, text, x, y, color, color, extraScale);
        }
    }

    // 重新加载字体（两个模块共享）
    public static void reloadCustomFont() {
        reloadCustomFont(ModConfig.fontConfig.selectedFont, ModConfig.fontConfig.fontResolution);
    }

    /**
     * 拖动"清晰度/描边"滑块期间**冻结字体重载**：只沿用当前已加载的字体渲染器画预览，
     * **停稳 1.25 秒后**才允许真正重载一次 —— 否则每变一格都会重新 STB 光栅化 → native 崩溃。
     */
    public static volatile boolean freezeFontReload = false;

    /**
     * [冻结期用·仅全局字体路径] 每个字体名"最近一次成功显示"的渲染器。
     * 预览 HUD 是"同一帧先画维度、后画群系、共用同一个渲染器"，若把冻结理解成"谁都不许换"，
     * 后画的群系字体就会残留给维度用（维度字体变成群系字体 ✗）。
     * 所以冻结期改为：能命中已有渲染器就**换指针**（零光栅化 ✔），命中不了就退回该字体上次的样子 ✔。
     */
    private static final java.util.Map<String, FontRenderer> LAST_FONT_RENDERER = new java.util.HashMap<>();

    /**
     * [A] 领域预览动画/预览用：**强制**重新尝试加载该字体 —— 先清掉"本地没有这个字体"的记忆 ✗，
     * 再正常加载 ✔。（限制模式 + 本地非库字体：之前那次"文件不在"被记住后，文件后来出现也永远不加载 ✗，
     * 表现就是"预览 HUD 正常、预览动画却一直不显示字体" ✗。）
     */
    public static void forceReloadFont(String fontName, int resolution) {
        if (fontName == null) return;
        try {
            synchronized (WARNED_MISSING_FONTS) {
                WARNED_MISSING_FONTS.removeIf(k -> k != null && k.startsWith(fontName + "_"));
            }
        } catch (Exception ignored) {
        }
        reloadCustomFont(fontName, resolution);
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

            // 已经知道"本地没有这个字体"→ 直接回退默认字体：**不读盘、不重复打印**
            // （否则领域里用库字体贴图时，每帧都会刷一遍"字体文件不存在"）
            if (WARNED_MISSING_FONTS.contains(cacheKey)) {
                customFontRenderer = null;
                currentLoadedFont = "默认";
                currentLoadedResolution = resolution;
                currentLoadedOutlineThickness = outlineThickness;
                return;
            }
            if (FONT_CACHE.containsKey(cacheKey)) {
                customFontRenderer = FONT_CACHE.get(cacheKey);
                currentLoadedFont = fontName;
                currentLoadedResolution = resolution;
                currentLoadedOutlineThickness = outlineThickness;
                lazyLoadAttempted = false;
                return;
            }

            MinecraftClient mc = MinecraftClient.getInstance();
            File fontFile = null;

            // 领域资源优先使用存档目录（随存档保存）
            if (mc.isInSingleplayer() && mc.getServer() != null) {
                File domainFontFolder = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getDomainFontsDir(mc.getServer());
                File[] domainFiles = domainFontFolder.listFiles();
                if (domainFiles != null) {
                    for (File f : domainFiles) {
                        String name = f.getName();
                        String nameWithoutExt = name.substring(0, name.lastIndexOf('.'));
                        if (nameWithoutExt.equals(fontName)) {
                            fontFile = f;
                            break;
                        }
                    }
                }
            }
            // 客户端缓存（多人按需下载）
            if (fontFile == null) {
                fontFile = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findClientResource(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT, fontName);
            }
            // 全局 config
            if (fontFile == null) {
                File fontFolder = new File(mc.runDirectory, "config/better-biome-display/fonts/");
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
            }

            if (fontFile != null && fontFile.exists()
                    && com.example.darksoulsstylepatch.config.ResourceValidator.isLocalFontUsable(fontFile)) {
                // [回退共享画布] 画布已不再跨参数共享 → 这里**不需要**提前释放旧渲染器（之前这样做会导致
                // 花屏/裂字/位移：旧渲染器被关掉但 FONT_CACHE 里还留着它 ✗）。恢复成原逻辑 ✔。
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
                // 记下"本地没有这个字体"：之后不再每帧读盘/刷同样的错误（文件出现或换字体时会被清掉）
                WARNED_MISSING_FONTS.add(cacheKey);
                // [崩溃修复③] 加冷却：N 秒内不再为这个 key 重复走一遍
                FONT_MISS_COOLDOWN.put(cacheKey, System.currentTimeMillis() + FONT_MISS_COOLDOWN_MS);
                // 玩家本地没装这个字体属于正常情况（会自动用服务端贴图/回退默认）→ 只记为 debug
                com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 字体文件不存在：" + fontName);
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
    public static Text getDimensionName(Identifier dimensionId) {
        if (dimensionId == null) {
            return Text.literal("未知维度");
        }
        String namespace = dimensionId.getNamespace();
        String path = dimensionId.getPath();

        // 第一层：标准翻译键 dimension.namespace.path
        Text result = Text.translatable("dimension." + namespace + "." + path);
        if (!result.getString().startsWith("dimension.")) {
            return result;
        }

        // 第二层：备选翻译键 dimension_type.namespace.path
        result = Text.translatable("dimension_type." + namespace + "." + path);
        if (!result.getString().startsWith("dimension_type.")) {
            return result;
        }

        // 第三层：原版三个维度，使用 mod 自己的翻译键（跟随游戏语言，支持简中/繁中/英文等多语言）
        if ("minecraft".equals(namespace)) {
            switch (path) {
                case "overworld": return Text.translatable("better-biome-display.dimension.overworld");
                case "the_nether": return Text.translatable("better-biome-display.dimension.the_nether");
                case "the_end": return Text.translatable("better-biome-display.dimension.the_end");
            }
        }

        // 第四层：美化路径名（下划线变空格，首字母大写）
        String prettyName = prettifyDimensionPath(path);
        return Text.literal(prettyName);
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
    public static Text getBiomeName(Identifier biomeId) {
        if (biomeId == null) {
            return Text.translatable("better-biome-display.unknown_biome");
        }
        String namespace = biomeId.getNamespace();
        String path = biomeId.getPath();

        // 第一层：标准翻译键 biome.namespace.path
        Text result = Text.translatable("biome." + namespace + "." + path);
        if (!result.getString().startsWith("biome.")) {
            return result;
        }

        // 第二层：美化路径名（下划线变空格，首字母大写）
        // 比如 twilight_forest → Twilight Forest
        String prettyName = prettifyBiomePath(path);
        return Text.literal(prettyName);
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

    private static Text getCurrentBiomeText() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            return Text.literal("未知群系");
        }
        BlockPos pos = mc.player.getBlockPos();
        RegistryEntry<net.minecraft.world.biome.Biome> biomeEntry = mc.world.getBiome(pos);
        var biomeKey = biomeEntry.getKey().orElse(null);
        if (biomeKey == null) {
            return Text.literal("未知群系");
        }
        Identifier biomeId = biomeKey.getValue();
        return getBiomeName(biomeId);
    }

    private static Text getCurrentDimensionText() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            return Text.literal("未知维度");
        }
        var dimensionKey = mc.world.getRegistryKey();
        Identifier dimensionId = dimensionKey.getValue();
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

