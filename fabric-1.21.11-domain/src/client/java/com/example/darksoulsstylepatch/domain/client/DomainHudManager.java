package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.client.HudRenderer;
import com.example.darksoulsstylepatch.config.ModConfig;
import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.network.DomainPayloads;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.io.File;
import java.io.FileInputStream;

/**
 * 领域 HUD 管理器：
 * - 每 tick 检测玩家当前所在领域
 * - 进入领域：渲染领域背景 + 领域名文字（常驻显示），播放领域音效
 * - 离开领域：停止显示
 * - 在领域内抑制全局群系/维度 HUD（群系非常驻显示时）
 */
public class DomainHudManager {

    private static Domain currentDomain = null;
    private static long enterTime = 0;
    private static boolean soundPlayed = false;
    /** 是否已离开当前领域（动画播完后再清空，不中断播放）。 */
    private static boolean leaving = false;
    /** 最近一次已完整播放过的领域 id（避免在领域内循环重播）。 */
    private static java.util.UUID lastPlayedDomainId = null;
    /** 领域音效冷却表：领域UUID → 冷却到期时间戳（毫秒）。各领域独立倒计时，进入时 O(1) 查询。 */
    private static final java.util.Map<java.util.UUID, Long> soundCooldownMap = new java.util.HashMap<>();

    // ========== 领域名贴图（规格四重做：tick 预加载 + 渲染只读缓存） ==========
    /**
     * 领域名贴图缓存上限（LRU，按"最近使用"淘汰）。
     * **测试值 = 1**：只留当前领域那张，验证"淘汰时释放显存"。正式建议 8。
     */
    private static final int MAX_DOMAIN_TEXTURE_CACHE = 8;
    /** 贴图纹理缓存：贴图文件名(不含扩展) → Identifier。 */
    private static final java.util.Map<String, net.minecraft.util.Identifier> DOMAIN_TEXTURE_CACHE =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<String, net.minecraft.util.Identifier>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        java.util.Map.Entry<String, net.minecraft.util.Identifier> eldest) {
                    if (size() > MAX_DOMAIN_TEXTURE_CACHE) {
                        int[] sz = DOMAIN_TEXTURE_SIZE_CACHE.get(eldest.getKey());
                        long bytes = (sz != null && sz.length >= 4)
                                ? (long) sz[2] * (long) sz[3] * 4L : 0L;
                        DOMAIN_TEXTURE_SIZE_CACHE.remove(eldest.getKey());
                        // 关键：从 Map 移除的同时**销毁 GL 纹理**，否则显存里那 1MB 一直占着
                        try {
                            MinecraftClient mc = MinecraftClient.getInstance();
                            if (mc != null) mc.getTextureManager().destroyTexture(eldest.getValue());
                        } catch (Exception ignored) {
                        }
                        dtDestroyedCount++;
                        com.example.darksoulsstylepatch.util.BbdLog.diag(
                                "[BBD-DIAG] 领域贴图淘汰: " + eldest.getKey()
                                        + " 释放≈" + (bytes / 1048576L) + "MB"
                                        + " 当前=" + (size() - 1) + "张 上限=" + MAX_DOMAIN_TEXTURE_CACHE
                                        + " 累计加载=" + dtLoadedCount + " 销毁=" + dtDestroyedCount);
                        return true;
                    }
                    return false;
                }
            });
    /** 贴图尺寸缓存：文件名 → {width, height}。 */
    private static final java.util.Map<String, int[]> DOMAIN_TEXTURE_SIZE_CACHE = new java.util.HashMap<>();
    /** 统计：累计加载 / 销毁的贴图张数（用于验证淘汰是否真的释放）。 */
    private static int dtLoadedCount = 0;
    private static int dtDestroyedCount = 0;
    /** 加载失败的贴图（避免反复尝试 IO）。 */
    private static final java.util.Set<String> FAILED_DOMAIN_TEXTURES = new java.util.HashSet<>();
    /** 服务器明确没有的资源（found=false），不再阻塞显示（key = type.name() + "/" + name）。 */
    private static final java.util.Set<String> RESOURCE_DOWNLOAD_FAILED = new java.util.HashSet<>();
    /** 与 FontData 一致的纵向对齐系数。 */
    private static final float ALIGNMENT_SCALE = 0.89f;
    /**
     * 领域"身份"（名字+字体+上传者+来源，**不含清晰度/描边**）→ 上一次成功加载的贴图名(md5)。
     * 用途：预览兜底——贴图还没生成/下载完、本地又没有该字体时，沿用上一次成功的贴图（旧参数形状），
     * 避免预览直接空白。
     */
    private static final java.util.Map<String, String> LAST_GOOD_TEXTURE = new java.util.HashMap<>();
    /** 仅预览兜底用：非 null 时 renderDomainTextureWithStage 改用这张"已加载的贴图"（不影响游戏内 HUD）。 */
    private static String previewTextureOverride = null;

    /**
     * 资源库清单变化（服主替换了同名库文件、本地旧缓存已被清理）：
     * 清掉"下载失败"记录并就地重新拉取当前领域引用的资源，让新文件立即生效。
     */
    public static void onLibraryResourcesChanged() {
        RESOURCE_DOWNLOAD_FAILED.clear();
        FAILED_DOMAIN_TEXTURES.clear();
        if (currentDomain != null) {
            try {
                com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureResources(currentDomain);
                ensureDomainTextureLoaded(currentDomain);
            } catch (Exception ignored) {
            }
        }
    }

    /** 记录资源下载失败（服务器明确没有），isResourceReady 不再因它阻塞（回退显示）。 */
    public static void markResourceDownloadFailed(String key) {
        if (key != null) RESOURCE_DOWNLOAD_FAILED.add(key);
        if (key != null && key.startsWith("FONT_TEXTURE/")) {
            FAILED_DOMAIN_TEXTURES.add(key.substring("FONT_TEXTURE/".length()));
        }
    }

    /** 统计字符串（给内存日志用）：当前张数 / 估算占用 / 累计加载销毁。 */
    public static String textureStats() {
        long bytes = 0L;
        try {
            for (java.util.Map.Entry<String, net.minecraft.util.Identifier> e : DOMAIN_TEXTURE_CACHE.entrySet()) {
                int[] sz = DOMAIN_TEXTURE_SIZE_CACHE.get(e.getKey());
                if (sz != null && sz.length >= 4) {
                    bytes += (long) sz[2] * (long) sz[3] * 4L;
                }
            }
        } catch (Exception ignored) {
        }
        return DOMAIN_TEXTURE_CACHE.size() + "张/≈" + (bytes / 1048576L) + "MB"
                + "（累计加载=" + dtLoadedCount + " 销毁=" + dtDestroyedCount + "）";
    }

    /**
     * 清空"按服务器隔离"的资源内存态（服务器切换/退出世界时由 DomainResourceManager 调用）。
     * 贴图纹理缓存按"贴图文件名(md5)"作键，不同服务器上同名逻辑文件的贴图路径/内容可能不同，
     * 切换服务器后必须重新按新服务器的缓存目录加载；失败记录同理（避免上一服的失败阻塞新服显示）。
     * 注意：只清内存态，不删除任何缓存文件。
     */
    public static void clearResourceCaches() {
        // 先逐个销毁 GL 纹理，再清缓存表；直接 clear() 只清 Map 会让已上传的贴图纹理留在显存里。
        // 调用方都在客户端主线程（退出世界 / 切换服务器 / 限制模式 / 资源库文件更新）。
        java.util.List<net.minecraft.util.Identifier> toDestroy;
        synchronized (DOMAIN_TEXTURE_CACHE) {
            toDestroy = new java.util.ArrayList<>(DOMAIN_TEXTURE_CACHE.values());
            DOMAIN_TEXTURE_CACHE.clear();
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        for (net.minecraft.util.Identifier id : toDestroy) {
            try {
                if (mc != null) mc.getTextureManager().destroyTexture(id);
            } catch (Exception ignored) {
            }
            dtDestroyedCount++;
        }
        DOMAIN_TEXTURE_SIZE_CACHE.clear();
        FAILED_DOMAIN_TEXTURES.clear();
        RESOURCE_DOWNLOAD_FAILED.clear();
        LAST_GOOD_TEXTURE.clear();
        previewTextureOverride = null;
        // 后台解码任务也清掉：避免上一台服务器的图串到新服务器
        com.example.darksoulsstylepatch.client.AsyncTextureDecode.clear();
    }

    /**
     * 某个资源下载成功后调用：清掉它的"失败"标记，让渲染线程立刻重新尝试加载。
     * 场景：资源还在下载时渲染线程先试过一次、把文件名记进了失败集合（避免每帧重试），
     * 下载完成后如果不撤销这个标记，就会"永远不显示"（领域名字体贴图最常见）。
     */
    public static void clearFailedMarker(String typeName, String name) {
        if (typeName == null || name == null) return;
        RESOURCE_DOWNLOAD_FAILED.remove(typeName + "/" + name);
        if ("FONT_TEXTURE".equals(typeName)) {
            FAILED_DOMAIN_TEXTURES.remove(name);
        }
    }

    private DomainHudManager() {}

    public static boolean isInDomain() {
        return currentDomain != null;
    }

    public static Domain getCurrentDomain() {
        return currentDomain;
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> tick());
        HudRenderCallback.EVENT.register((context, tickCounterObj) -> render(context));
    }

    private static void tick() {
        // [D] 限制模式：清单齐 + 稳定 2 秒 → 执行一次非库缓存清理（只是一次时间比较，开销可忽略）
        try {
            com.example.darksoulsstylepatch.domain.client.DomainResourceManager.tickRestrictCleanup();
        } catch (Exception ignored) {
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            if (currentDomain != null) {
                currentDomain = null;
            }
            soundCooldownMap.clear();
            return;
        }
        BlockPos pos = mc.player.getBlockPos();
        Domain found = findDomainAt(pos);
        if (found != null) {
            if (found != currentDomain) {
                // 同名同参的相连/无缝切换：不重复播放（规格七.5），只切换当前引用，避免离开/覆盖判定出错
                if (shouldSuppressReplay(found)) {
                    currentDomain = found;
                    return;
                }
                // 在领域内：只有"新进入的领域"（且不是刚播放完的同一领域）才触发播放
                if (lastPlayedDomainId == null || !lastPlayedDomainId.equals(found.id)) {
                    // 多人：检查领域引用的资源本地是否有，缺失则请求服务器
                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureResources(found);
                    // 资源库来源的引用：进领域时刷新对应类型的资源库清单，
                    // 保证服主替换 server_lib 里的同名文件后能拿到新哈希 → 旧缓存失效 → 自动重下并显示新文件
                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager.refreshLibraryListsForDomain(found);
                    // 贴图：进入领域时预加载"领域名+字体"贴图到缓存（渲染帧只读缓存，不触发 IO）
                    ensureDomainTextureLoaded(found);
                    currentDomain = found;
                    // 资源未就绪时 enterTime=-1（等待下载完成后才开始播放计时），
                    // 保证第一次进入因下载延迟也能完整播放三阶段动画
                    enterTime = -1;
                    soundPlayed = false;
                    leaving = false;
                }
            }
        } else {
            // 离开领域：重置"已播放"记录（下次进入任意领域重播）；不中断当前播放
            lastPlayedDomainId = null;
            if (currentDomain != null) {
                leaving = true;
            }
        }
    }

    /** 判断进入 found 是否应抑制重播：与当前正在播/最近已完整播完的领域"同名同参"时返回 true。 */
    private static boolean shouldSuppressReplay(Domain found) {
        if (found == null) return false;
        // 正在播放/刚进入的领域（无缝切换到同参相邻领域）
        if (currentDomain != null && currentDomain != found && sameNameAndParams(currentDomain, found)) {
            return true;
        }
        // 最近一次完整播完的领域（尚未经过"空隙/离开"重置）
        if (lastPlayedDomainId != null && !lastPlayedDomainId.equals(found.id)) {
            Domain played = findDomainById(lastPlayedDomainId);
            if (played != null && sameNameAndParams(played, found)) {
                return true;
            }
        }
        return false;
    }

    private static Domain findDomainById(java.util.UUID id) {
        if (id == null) return null;
        for (Domain d : DomainManager.getAll()) {
            if (id.equals(d.id)) return d;
        }
        return null;
    }

    /** 同名 + 文字/背景/音效参数相同（"同名同参相连领域不重复显示"的判定）。 */
    private static boolean sameNameAndParams(Domain a, Domain b) {
        if (a == null || b == null) return false;
        String na = a.name == null ? "" : a.name;
        String nb = b.name == null ? "" : b.name;
        if (!na.equals(nb)) return false;
        return cfgJson(a.textConfig).equals(cfgJson(b.textConfig))
                && cfgJson(a.backgroundConfig).equals(cfgJson(b.backgroundConfig))
                && cfgJson(a.soundConfig).equals(cfgJson(b.soundConfig));
    }

    private static String cfgJson(Object o) {
        return o == null ? "" : new com.google.gson.Gson().toJson(o);
    }

    private static Domain findDomainAt(BlockPos pos) {
        for (Domain d : DomainManager.getAll()) {
            if (d.shape != null && !d.shape.isEmpty() && d.shape.contains(pos.getX(), pos.getY(), pos.getZ())) {
                // 本地只有摘要（没有三套渲染参数）→ 请求详情补全
                // （requestDomainDetail 内部有 2 秒节流，每帧调用不会刷请求）
                if (d.textConfig == null && d.backgroundConfig == null && d.soundConfig == null) {
                    try {
                        com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.requestDomainDetail(d.id);
                    } catch (Exception ignored) {
                    }
                }
                return d;
            }
        }
        return null;
    }

    /** 重置所有领域音效冷却（与全局音效冷却重置时机保持一致：保存设置/切换维度时由 HudRenderer 调用）。 */
    public static void resetSoundCooldowns() {
        soundCooldownMap.clear();
    }

    /**
     * 打断当前领域 HUD 播放（与全局打开设置界面/切换维度的打断逻辑一致）。
     * 保留 lastPlayedDomainId，防止打断后玩家仍停留在领域内导致立即重播。
     * 由 HudRenderer 的 resetAllStateForSettingsScreen / resetAllDisplayOnDimensionSwitch 调用。
     */
    public static void resetDisplayState() {
        if (currentDomain != null) {
            lastPlayedDomainId = currentDomain.id;
        }
        currentDomain = null;
        leaving = false;
        enterTime = 0;
        soundPlayed = false;
    }

    /** 彻底清空领域 HUD 状态（退出世界时调用，含音效冷却与播放记录）。 */
    public static void resetAll() {
        currentDomain = null;
        leaving = false;
        enterTime = 0;
        soundPlayed = false;
        lastPlayedDomainId = null;
        soundCooldownMap.clear();
    }

    /** 三阶段不透明度全为100%时该模块为常驻显示（不播动画、持续显示）。 */
    private static boolean isAll100(ModConfig.Stage s) {
        return s.opacity >= 100;
    }

    /**
     * 领域引用的自定义资源是否本地就绪（多人按需下载完成）。
     * 未就绪时不渲染，等下载完成后下一 tick 自动显示。
     * 单机（存档目录/全局 config）始终就绪。
     */
    private static boolean isResourceReady(Domain d) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return true;
        // 进服屏蔽期（清单到达+清理完成前，最多 8 秒）：领域资源一律先不加载/不渲染
        if (DomainResourceManager.isDomainResourceBlocked()) return false;
        // 单机：资源已随存档复制，认为就绪
        if (mc.getServer() != null && mc.isInSingleplayer()) return true;

        // 字体贴图：多人玩家需要"领域名+字体"贴图下载完成才显示领域名（规格四）。
        // 服务器明确没有的贴图（found=false）不阻塞，回退逐字渲染/默认字体（需求第9条）。
        if (d.textConfig != null && d.textConfig.selectedFont != null
                && !"默认".equals(d.textConfig.selectedFont)
                && !d.textConfig.selectedFont.isEmpty()) {
            String texKey = com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT_TEXTURE.name()
                    + "/" + com.example.darksoulsstylepatch.domain.client.DomainResourceManager.domainTextureName(d);
            if (!RESOURCE_DOWNLOAD_FAILED.contains(texKey)
                    && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findClientResource(
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT_TEXTURE,
                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager.domainTextureName(d)) == null) {
                return false; // 下载中 → 等待下载完成后显示
            }
        }
        // 背景（服务器没有的背景不阻塞，只不显示背景）
        if (d.backgroundConfig != null && d.backgroundConfig.selectedImage != null
                && !"空".equals(d.backgroundConfig.selectedImage)
                && !d.backgroundConfig.selectedImage.isEmpty()) {
            String bgKey = com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND.name()
                    + "/" + d.backgroundConfig.selectedImage;
            if (!RESOURCE_DOWNLOAD_FAILED.contains(bgKey)
                    && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findClientResource(
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND,
                    d.backgroundConfig.selectedImage) == null) {
                return false; // 下载中 → 等待
            }
        }
        // 音效（缺失不阻塞显示，仅不播放）
        return true;
    }

    /** 领域文字（领域名）是否常驻显示。 */
    private static boolean isTextConstant(Domain d) {
        return d.textConfig != null
                && isAll100(d.textConfig.fadeInStage) && isAll100(d.textConfig.stayStage) && isAll100(d.textConfig.fadeOutStage);
    }

    /** 领域背景是否常驻显示。 */
    private static boolean isBgConstant(Domain d) {
        return d.backgroundConfig != null
                && isAll100(d.backgroundConfig.fadeInStage) && isAll100(d.backgroundConfig.stayStage) && isAll100(d.backgroundConfig.fadeOutStage);
    }

    private static void render(DrawContext context) {
        // 打开设置界面（全局或领域）时不渲染领域 HUD，与全局 HUD 的 isInSettingsScreen 逻辑一致
        if (HudRenderer.isInSettingsScreen) return;
        if (currentDomain == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;

        // 多人按需下载的资源未就绪时不渲染（等待下载完成后才启动播放计时，保证完整动画）
        if (enterTime < 0) {
            // 未就绪：继续检查是否已请求；未请求则补发（防止请求丢失后卡死）
            if (!isResourceReady(currentDomain)) {
                com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureResources(currentDomain);
                return;
            }
            // 资源就绪：此刻才启动播放计时，完整播放三阶段动画（淡入/显示/淡出）
            enterTime = System.currentTimeMillis();
        }

        int screenCenterX = mc.getWindow().getScaledWidth() / 2;
        int screenCenterY = mc.getWindow().getScaledHeight() / 2;

        long currentTime = System.currentTimeMillis();
        long elapsedMs = currentTime - enterTime;

        ModConfig.BiomeBackgroundConfig bgCfg = currentDomain.backgroundConfig;
        ModConfig.BiomeDisplayConfig textCfg = currentDomain.textConfig;

        // 与全局群系/维度 HUD 完全一致的逻辑：变更时播放三阶段动画，播完消失
        long bgFadeInMs = bgCfg != null ? Math.max(2, bgCfg.getStageTimeInTicks(bgCfg.fadeInStage)) * 50L : 0;
        long bgStayMs = bgCfg != null ? Math.max(2, bgCfg.getStageTimeInTicks(bgCfg.stayStage)) * 50L : 0;
        long bgFadeOutMs = bgCfg != null ? Math.max(2, bgCfg.getStageTimeInTicks(bgCfg.fadeOutStage)) * 50L : 0;
        long bgTotalMs = bgFadeInMs + bgStayMs + bgFadeOutMs;

        long textFadeInMs = textCfg != null ? Math.max(2, textCfg.getStageTimeInTicks(textCfg.fadeInStage)) * 50L : 0;
        long textStayMs = textCfg != null ? Math.max(2, textCfg.getStageTimeInTicks(textCfg.stayStage)) * 50L : 0;
        long textFadeOutMs = textCfg != null ? Math.max(2, textCfg.getStageTimeInTicks(textCfg.fadeOutStage)) * 50L : 0;
        long textTotalMs = textFadeInMs + textStayMs + textFadeOutMs;

        long bgDelayMs = bgCfg != null ? bgCfg.getDisplayDelayInTicks() * 50L : 0;
        long textDelayMs = textCfg != null ? textCfg.getDisplayDelayInTicks() * 50L : 0;

        boolean textConstant = isTextConstant(currentDomain);
        boolean bgConstant = isBgConstant(currentDomain);

        // ========== 结束条件 ==========
        // 所有非常驻模块都播放完毕时结束显示；全部常驻时离开立即停止
        boolean bgFinished = bgConstant || elapsedMs > bgTotalMs + bgDelayMs;
        boolean textFinished = textConstant || elapsedMs > textTotalMs + textDelayMs;

        if (textConstant && bgConstant && leaving) {
            // 全部常驻：离开领域立即停止显示
            currentDomain = null;
            leaving = false;
            return;
        }

        if (bgFinished && textFinished) {
            // 记录已播放的领域（避免在领域内循环重播）
            if (currentDomain != null) {
                lastPlayedDomainId = currentDomain.id;
            }
            currentDomain = null;
            leaving = false;
            return;
        }

        // ========== 渲染背景 ==========
        if (bgConstant) {
            // 常驻：固定显示不播动画（elapsedMs=0 → 永不 finished）
            if (bgCfg != null) {
                renderRealBackground(context, screenCenterX, screenCenterY, bgCfg,
                        0, bgFadeInMs, bgStayMs, bgFadeOutMs, bgTotalMs);
            }
        } else {
            // 按进度渲染
            long bgEffectiveMs = elapsedMs - bgDelayMs;
            if (bgCfg != null && bgEffectiveMs >= 0 && bgEffectiveMs <= bgTotalMs) {
                renderRealBackground(context, screenCenterX, screenCenterY, bgCfg,
                        bgEffectiveMs, bgFadeInMs, bgStayMs, bgFadeOutMs, bgTotalMs);
            }
        }

        // ========== 渲染领域名文字 ==========
        String domainName = currentDomain.name == null || currentDomain.name.isEmpty() ? "(未命名)" : currentDomain.name;
        // 游戏内：优先用"领域名+字体"贴图显示（规格四），贴图不可用回退逐字渲染
        boolean textureMode = useTextureForText();
        if (textConstant) {
            // 常驻：固定显示不播动画（persistent 模式）
            if (textCfg != null) {
                if (textureMode) {
                    renderRealModuleTexture(context, screenCenterX, screenCenterY, domainName,
                            textCfg, true, 1, 0, Long.MAX_VALUE, 0, Long.MAX_VALUE);
                } else {
                    renderRealModule(context, screenCenterX, screenCenterY,
                            Text.literal(domainName), false,
                            1, 0, Long.MAX_VALUE, 0, Long.MAX_VALUE,
                            textCfg, true);
                }
            }
        } else {
            // 按进度渲染
            long textEffectiveMs = elapsedMs - textDelayMs;
            if (textCfg != null && textEffectiveMs >= 0 && textEffectiveMs <= textTotalMs) {
                if (textureMode) {
                    renderRealModuleTexture(context, screenCenterX, screenCenterY, domainName,
                            textCfg, false,
                            textEffectiveMs, textFadeInMs, textStayMs, textFadeOutMs, textTotalMs);
                } else {
                    renderRealModule(context, screenCenterX, screenCenterY,
                            Text.literal(domainName), false,
                            textEffectiveMs, textFadeInMs, textStayMs, textFadeOutMs, textTotalMs,
                            textCfg, false);
                }
            }
        }

        // 进入时播放领域音效（音效文件还没下载好时本轮不置位，下一帧继续尝试，避免"有时候没声音"）
        if (!soundPlayed) {
            soundPlayed = currentDomain.soundConfig == null || playDomainSound();
        }
    }

    private static void renderRealBackground(DrawContext context, int cx, int cy,
                                             ModConfig.BiomeBackgroundConfig config,
                                             long elapsed, long fadeIn, long stay, long fadeOut, long total) {
        try {
            HudRenderer.renderRealBackgroundHUD(context, cx, cy, config, elapsed, fadeIn, stay, fadeOut, total);
        } catch (Exception e) {
            System.err.println("[BBD/Hud] 领域背景渲染异常：" + e.getMessage());
        }
    }



    /**
     * 进世界后预热：**只解码一张**本地已有的领域名贴图。
     *
     * 目的不是把所有贴图都加载好，而是把"读 png → 解码 → 上传纹理"这条代码路径
     * 走热（类加载 + JIT + GL 初始化）。走热之后，之后再解码别的贴图都是毫秒级，
     * 所以第一次进领域就不会再卡。
     *
     * @return 预热是否真的做了一次（没有可用的本地贴图时返回 false）
     */
    public static boolean warmUpTexturePath() {
        for (Domain d : DomainManager.getAll()) {
            if (d == null || d.textConfig == null) continue;
            // 只挑"本地已经有 png"的：没文件的等下载完再解码，否则会被记成失败
            if (!com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                    .hasLocalFontTexture(d)) continue;
            long t0 = System.nanoTime();
            getDomainTexture(d);   // 内部幂等：已加载则直接返回缓存
            com.example.darksoulsstylepatch.util.BbdLog.timeIfSlow("预热贴图解码", t0, 1);
            com.example.darksoulsstylepatch.util.BbdLog.diag(
                    "[BBD-DIAG] 预热领域贴图: name=" + d.name);
            return true;
        }
        return false;
    }

    /**
     * 进入领域时（tick）预加载领域名贴图到缓存。渲染帧不调用本方法，只读缓存。
     * 幂等：已加载/已失败都短路，不会重复 IO。
     */
    private static void ensureDomainTextureLoaded(Domain d) {
        if (d == null || d.textConfig == null) return;
        getDomainTexture(d);
    }

    /**
     * 读取/加载"领域名+字体"贴图纹理（渲染线程调用，GL 安全）。
     * 缓存命中 / 失败标记都短路，只首次真正读文件 + 上传纹理；
     * 之后每次返回缓存 Identifier，绝不触发 native IO / GL 上传。
     */
    private static net.minecraft.util.Identifier getDomainTexture(Domain d) {
        // 进服屏蔽期：**不读任何领域贴图文件**（避免自由模式留下的文件在清理前被用到）
        if (DomainResourceManager.isDomainResourceBlocked()) return null;
        String texName = DomainResourceManager.domainTextureName(d);
        if (DOMAIN_TEXTURE_CACHE.containsKey(texName)) return DOMAIN_TEXTURE_CACHE.get(texName);
        if (FAILED_DOMAIN_TEXTURES.contains(texName)) return null;

        // ===== 后台解码结果（解 PNG 是大头，挪出主线程） =====
        Object decodeState = com.example.darksoulsstylepatch.client.AsyncTextureDecode.poll("ft:" + texName);
        if (decodeState == com.example.darksoulsstylepatch.client.AsyncTextureDecode.PENDING) {
            return null;   // 还在解，这一帧先不显示（延迟显示机制会兜住）
        }
        if (decodeState == com.example.darksoulsstylepatch.client.AsyncTextureDecode.FAILED) {
            FAILED_DOMAIN_TEXTURES.add(texName);
            return null;
        }
        if (decodeState != com.example.darksoulsstylepatch.client.AsyncTextureDecode.NOT_SUBMITTED) {
            return uploadDomainTexture(d, texName, (java.awt.image.BufferedImage) decodeState);
        }

        System.out.println("[BBD] tex LOAD_START " + texName);

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return null;

        File textureFile = null;
        // 1. 存档 fonts/（单机/局域网 host 随存档保存的领域名贴图，
        //    兼容 "名字__哈希"（玩家上传）与 "名字"（syncFontTextures 生成）两种格式）
        if (mc.isInSingleplayer() && mc.getServer() != null) {
            try {
                textureFile = DomainResourceManager.findClientResource(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT_TEXTURE, texName);
            } catch (Exception ignored) {
            }
        }
        // 2. 客户端缓存（多人按需下载的字体贴图）
        if (textureFile == null) {
            try {
                textureFile = DomainResourceManager.findClientResource(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT_TEXTURE, texName);
            } catch (Exception ignored) {
            }
        }

        if (textureFile == null) {
            FAILED_DOMAIN_TEXTURES.add(texName);
            return null;
        }

        // 解码（ImageIO）挪到后台线程；这一帧还没解好 → 返回 null，调用方下一帧再取。
        final File fileToDecode = textureFile;
        com.example.darksoulsstylepatch.client.AsyncTextureDecode.submit("ft:" + texName,
                () -> javax.imageio.ImageIO.read(fileToDecode));
        return null;
    }

    /**
     * 主线程：把后台解好的 BufferedImage 变成 GL 纹理。
     *
     * 逐像素复制 + 上传仍在主线程，但这部分只有几毫秒（解 PNG 才是大头）。
     */
    private static net.minecraft.util.Identifier uploadDomainTexture(Domain d, String texName,
                                                                    java.awt.image.BufferedImage img) {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null) return null;
            int origW = img.getWidth(), origH = img.getHeight();
            if (origW <= 0 || origH <= 0) {
                FAILED_DOMAIN_TEXTURES.add(texName);
                return null;
            }

            // pad 到 2 次幂（纹理尺寸；与官方地图 128x128 一致避免非 2 次幂上传路径）
            int texW = 1; while (texW < origW) texW <<= 1;
            int texH = 1; while (texH < origH) texH <<= 1;

            String safePath = texName.replaceAll("[^a-zA-Z0-9._-]", "_");
            java.util.function.Supplier<String> nameSupplier = () -> "better-biome-display:domainfont/" + safePath;
            net.minecraft.util.Identifier textureId =
                    net.minecraft.util.Identifier.of("better-biome-display", "domainfont/" + safePath);

            // 官方地图同款：空图构造（不自动上传，无 stbi，useMipmaps=true 与地图 128x128,true 一致）
            // → 像素填充 → 手动 upload()
            net.minecraft.client.texture.NativeImageBackedTexture texture =
                    new net.minecraft.client.texture.NativeImageBackedTexture(nameSupplier, texW, texH, true);
            net.minecraft.client.texture.NativeImage texImg = texture.getImage();
            for (int y = 0; y < origH; y++) {
                for (int x = 0; x < origW; x++) {
                    texImg.setColorArgb(x, y, img.getRGB(x, y));
                }
            }
            texture.upload();
            mc.getTextureManager().registerTexture(textureId, texture);
            System.out.println("[BBD] tex LOADED " + texName + " " + origW + "x" + origH + "->" + texW + "x" + texH);

            DOMAIN_TEXTURE_CACHE.put(texName, textureId);
            DOMAIN_TEXTURE_SIZE_CACHE.put(texName, new int[]{origW, origH, texW, texH});
            dtLoadedCount++;
            // 记住"该领域这一次成功用的贴图"：预览兜底时（贴图未生成/未下载完且本地无字体）复用它
            LAST_GOOD_TEXTURE.put(textureIdentity(d), texName);
            return textureId;
        } catch (Exception e) {
            FAILED_DOMAIN_TEXTURES.add(texName);
            System.err.println("[BBD] 领域名贴图加载失败：" + texName + " -> " + e);
            return null;
        }
    }

    /** 预览动画期间临时指定的"预览领域"（只用于贴图渲染；游戏内 HUD 不受影响）。 */
    private static com.example.darksoulsstylepatch.domain.Domain previewTexDomain = null;

    /** 贴图渲染用哪个领域：预览动画期间用预览领域，其余用"当前所在领域"。 */
    private static com.example.darksoulsstylepatch.domain.Domain texDomain() {
        // **预览优先**：预览动画时必须用"被预览的领域"的贴图（之前 currentDomain 优先 →
        // 玩家站在某个领域里开设置界面做预览动画时，用的是"站着的那个领域"的贴图 → 动画里没有字体 HUD）
        return previewTexDomain != null ? previewTexDomain : currentDomain;
    }

    /**
     * **预览动画用**：有字体贴图就用贴图渲染领域名（与游戏内 HUD / 预览 HUD 完全同一套逻辑）。
     * @return true = 已用贴图绘制；false = 没有贴图，调用方继续走逐字渲染
     */
    public static boolean renderDomainNameTextureForPreview(DrawContext context, int screenCenterX, int screenCenterY,
                                                            com.example.darksoulsstylepatch.domain.Domain d,
                                                            String text, ModConfig.BiomeDisplayConfig config,
                                                            long elapsed, long fadeIn, long stay, long fadeOut, long total) {
        if (d == null || !hasDomainTexture(d)) return false;
        previewTexDomain = d;
        try {
            renderRealModuleTexture(context, screenCenterX, screenCenterY, text, config,
                    false, elapsed, fadeIn, stay, fadeOut, total);
        } finally {
            previewTexDomain = null;
        }
        return true;
    }

    /** 领域文字是否用"保存时生成的贴图"渲染：非默认字体且贴图可用。 */
    private static boolean useTextureForText() {
        ModConfig.BiomeDisplayConfig cfg = currentDomain != null ? currentDomain.textConfig : null;
        if (cfg == null) return false;
        if (cfg.selectedFont == null || cfg.selectedFont.isEmpty() || "默认".equals(cfg.selectedFont)) {
            return false;
        }
        return getDomainTexture(currentDomain) != null;
    }

    /**
     * 用"领域名+字体"贴图渲染领域名（游戏内路径，规格四）。
     * 复刻 renderRealModuleHUD 的动画插值/缩放/对齐/阴影逻辑，
     * 但用整张贴图绘制（白色字 → 颜色乘染，支持动态颜色/透明度）。
     * persistent=true 时常驻固定显示。
     */
    private static void renderRealModuleTexture(DrawContext context, int screenCenterX, int screenCenterY,
                                                String text, ModConfig.BiomeDisplayConfig config,
                                                boolean persistent, long elapsed,
                                                long fadeIn, long stay, long fadeOut, long total) {
        try {
            net.minecraft.util.Identifier textureId = getDomainTexture(texDomain());
            if (textureId == null) return;
            int[] size = DOMAIN_TEXTURE_SIZE_CACHE.get(DomainResourceManager.domainTextureName(texDomain()));
            if (size == null) return;
            int imgW = size[0], imgH = size[1];
            if (imgW <= 0 || imgH <= 0) return;

            // persistent：固定在 stayStage（100% 不透明度），永不结束
            if (persistent) {
                fadeIn = 0;
                stay = Long.MAX_VALUE;
                fadeOut = 0;
                total = Long.MAX_VALUE;
                elapsed = 1;
            }

            // ========== 三阶段插值（与 renderRealModuleHUD 一致） ==========
            float progress;
            ModConfig.Stage fromStage;
            ModConfig.Stage toStage;

            if (elapsed <= fadeIn) {
                progress = Math.max(0.0f, Math.min(1.0f, (float) elapsed / fadeIn));
                progress = easeCubicInOut(progress);
                fromStage = config.fadeInStage;
                toStage = config.stayStage;
            } else if (elapsed <= fadeIn + stay) {
                fromStage = config.stayStage;
                toStage = config.stayStage;
                progress = 1.0f;
            } else if (elapsed <= total) {
                progress = Math.max(0.0f, Math.min(1.0f, (float) (elapsed - fadeIn - stay) / fadeOut));
                progress = easeCubicInOut(progress);
                fromStage = config.stayStage;
                toStage = config.fadeOutStage;
            } else {
                return; // 动画结束
            }

            FloatStage cs = interpolateStage(fromStage, toStage, progress);
            // ⚠️ 这里必须用 texDomain()：预览动画时 currentDomain 是 null（用的是 previewTexDomain），
            // 以前写死 currentDomain 会导致"预览动画里没有字体 HUD"。
            renderDomainTextureWithStage(context, screenCenterX, screenCenterY, text, config, cs, texDomain());
        } catch (Exception e) {
            System.err.println("[BBD/Hud] 领域贴图渲染异常：" + e.getMessage());
        }
    }

    /** 用给定阶段参数绘制领域名贴图（游戏内动画与设置界面预览共用）。 */
    private static void renderDomainTextureWithStage(DrawContext context, int screenCenterX, int screenCenterY,
                                                     String text, ModConfig.BiomeDisplayConfig config,
                                                     FloatStage cs, Domain domain) {
        try {
            // 预览兜底时可能指定"用上一张成功的贴图"（previewTextureOverride）；游戏内 HUD 走默认逻辑
            String overrideTex = previewTextureOverride;
            String texNameForDraw = overrideTex != null ? overrideTex
                    : DomainResourceManager.domainTextureName(domain);
            net.minecraft.util.Identifier textureId = overrideTex != null
                    ? DOMAIN_TEXTURE_CACHE.get(overrideTex) : getDomainTexture(domain);
            if (textureId == null) return;
            int[] size = DOMAIN_TEXTURE_SIZE_CACHE.get(texNameForDraw);
            if (size == null) return;
            int imgW = size[0], imgH = size[1];
            if (imgW <= 0 || imgH <= 0) return;

            float renderX = screenCenterX + config.baseX + cs.x;
            float renderY = screenCenterY + config.baseY + cs.y;
            float alpha = Math.max(0.0f, Math.min(1.0f, cs.opacity / 100.0f));
            int alphaInt = (int) (alpha * 255);
            if (alphaInt <= 0) return;

            int colorR = clamp255(cs.r);
            int colorG = clamp255(cs.g);
            int colorB = clamp255(cs.b);
            int textColor = (alphaInt << 24) | (colorR << 16) | (colorG << 8) | colorB;

            float fontSizeScale = Math.max(0.01f, config.fontSize / 100.0f);
            float stageScaleX = Math.max(0.01f, cs.scaleX / 100.0f);
            float stageScaleY = Math.max(0.01f, cs.scaleY / 100.0f);
            float totalScaleX = fontSizeScale * stageScaleX;
            float totalScaleY = fontSizeScale * stageScaleY;

            // 贴图基准尺寸（生成于分辨率 res，绘制基准与 FontRenderer 对齐）
            float res = Math.max(1, Math.min(config.fontResolution, 8));
            float baseW = imgW * ALIGNMENT_SCALE / (2.0f * res);
            float baseH = imgH * ALIGNMENT_SCALE / (2.0f * res);

            // 对齐宽度/高度：**只在"本地字体已就绪"时**才用逐字宽度去算；
            // 否则直接用贴图宽高兜底——避免"有贴图但本地没有字体文件"时去加载 TTF
            // （那会读盘 + 报"字体文件不存在"，而这里本来就只需要画贴图）。
            float textWidth = baseW;
            float fontHeight = baseH;
            if (com.example.darksoulsstylepatch.client.HudRenderer.isCustomFontRendererAvailable()) {
                textWidth = com.example.darksoulsstylepatch.client.HudRenderer.getCustomFontStringWidth(text, 1.0f);
                fontHeight = com.example.darksoulsstylepatch.client.HudRenderer.getCustomFontHeight();
                if (textWidth <= 0 || fontHeight <= 0) {
                    textWidth = baseW;
                    fontHeight = baseH;
                }
            }
            float drawLeft;
            switch (config.textAlign) {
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
            float drawTop = renderY;

            // 缩放轴心 = 绘制矩形几何中心
            float pivotX = drawLeft + textWidth / 2.0f;
            float pivotY = drawTop + fontHeight / 2.0f;

            org.joml.Matrix3x2f temp = new org.joml.Matrix3x2f(context.getMatrices());
            context.getMatrices().translate(pivotX, pivotY);
            context.getMatrices().scale(totalScaleX, totalScaleY);
            context.getMatrices().translate(-pivotX, -pivotY);

            // 阴影（柔和阴影 / 普通阴影，与逐字渲染一致）
            if (config.shadowEnabled) {
                float shadowAlphaMul = config.softShadowEnabled ? 0.25f : 0.5f;
                int shadowAlphaInt = Math.max(0, Math.min(255, (int) (alphaInt * shadowAlphaMul)));
                int shadowColor = (shadowAlphaInt << 24) | 0x000000;
                float shadowOffsetX = (float) config.shadowX / fontSizeScale / 2.0f;
                float shadowOffsetY = (float) config.shadowY / fontSizeScale / 2.0f;
                if (config.softShadowEnabled) {
                    shadowOffsetX += 1.0f / fontSizeScale / 2.0f;
                    shadowOffsetY += 1.0f / fontSizeScale / 2.0f;
                }
                org.joml.Matrix3x2f shadowMatrix = new org.joml.Matrix3x2f(context.getMatrices());
                context.getMatrices().translate(shadowOffsetX, shadowOffsetY);
                drawDomainTexture(context, textureId, drawLeft, drawTop, baseW, baseH, imgW, imgH, size[2], size[3], shadowColor);
                context.getMatrices().set(shadowMatrix);
            }

            drawDomainTexture(context, textureId, drawLeft, drawTop, baseW, baseH, imgW, imgH, size[2], size[3], textColor);

            context.getMatrices().set(temp);
        } catch (Exception e) {
            System.err.println("[BBD/Hud] 领域贴图渲染异常：" + e.getMessage());
        }
    }

    /** 领域设置界面预览：无字体库时用字体贴图渲染预览 HUD。 */
    public static void renderDomainTexturePreview(DrawContext context, int screenCenterX, int screenCenterY,
                                                  Domain domain, String text, ModConfig.Stage stage) {
        if (domain == null || domain.textConfig == null || stage == null) return;
        FloatStage cs = new FloatStage();
        cs.x = stage.x;
        cs.y = stage.y;
        cs.scaleX = stage.scaleX;
        cs.scaleY = stage.scaleY;
        cs.opacity = stage.opacity;
        cs.r = stage.r;
        cs.g = stage.g;
        cs.b = stage.b;
        renderDomainTextureWithStage(context, screenCenterX, screenCenterY, text, domain.textConfig, cs, domain);
    }

    /** 该领域是否有可用的字体贴图（用于无字体库时预览回退）。 */
    public static boolean hasDomainTexture(Domain d) {
        if (d == null || d.textConfig == null) return false;
        String font = d.textConfig.selectedFont;
        if (font == null || font.isEmpty() || "默认".equals(font)) return false;
        return getDomainTexture(d) != null;
    }

    /**
     * 领域"身份"（名字+字体+上传者+来源，**不含清晰度/描边**）：
     * 用来记住/找回"该领域上一次成功加载过的贴图"。参数（清晰度/描边）一变就是另一张贴图名，
     * 但身份不变 → 预览兜底时能拿回上一次那张。
     */
    private static String textureIdentity(Domain d) {
        if (d == null || d.textConfig == null) return "";
        String font = d.textConfig.selectedFont == null ? "默认" : d.textConfig.selectedFont;
        String uploader = d.textConfig.fontUploader == null ? "" : d.textConfig.fontUploader;
        String origin = DomainResourceManager.resolveLibraryOrigin(d.textConfig.selectedFontFromLibrary,
                DomainPayloads.ResourceType.FONT, font) ? "L" : "U";
        return DomainResourceManager.domainDisplayName(d) + "|" + font + "|" + uploader + "|" + origin;
    }

    /**
     * 预览（贴图优先）：当前参数的贴图可用 → 画它并返回 true；不可用返回 false（调用方继续回退）。
     * 与游戏内 HUD 的 {@code useTextureForText()} 规则一致。
     */
    public static boolean renderDomainTexturePreviewIfAvailable(DrawContext context, int screenCenterX,
                                                                int screenCenterY, Domain domain, String text,
                                                                ModConfig.Stage stage) {
        if (domain == null || domain.textConfig == null || stage == null) return false;
        if (!hasDomainTexture(domain)) return false;
        renderDomainTexturePreview(context, screenCenterX, screenCenterY, domain, text, stage);
        return true;
    }

    /**
     * 预览兜底：用"该领域上一次成功加载过的贴图"渲染（可能是旧参数的形状）并返回 true；没有则 false。
     * 场景：限制模式下用库字体——贴图还没生成/下载完，且本地没有该字体文件 → 不至于预览空白。
     */
    public static boolean renderLastGoodDomainTexturePreview(DrawContext context, int screenCenterX,
                                                             int screenCenterY, Domain domain, String text,
                                                             ModConfig.Stage stage) {
        if (domain == null || domain.textConfig == null || stage == null) return false;
        String lastTex = LAST_GOOD_TEXTURE.get(textureIdentity(domain));
        if (lastTex == null || !DOMAIN_TEXTURE_CACHE.containsKey(lastTex)) return false;
        previewTextureOverride = lastTex;
        try {
            renderDomainTexturePreview(context, screenCenterX, screenCenterY, domain, text, stage);
        } finally {
            previewTextureOverride = null;
        }
        return true;
    }

    /**
     * 绘制领域名贴图（白色字 + 颜色乘染）。
     * 用矩阵做浮点等比缩放，绘制原始像素尺寸：
     * translate(x,y) → scale(w/imgW, h/imgH) → 绘制 imgW×imgH。
     */
    private static void drawDomainTexture(DrawContext context, net.minecraft.util.Identifier textureId,
                                          float x, float y, float w, float h,
                                          int imgW, int imgH, int texW, int texH, int color) {
        if (imgW <= 0 || imgH <= 0) return;
        org.joml.Matrix3x2f saved = new org.joml.Matrix3x2f(context.getMatrices());
        context.getMatrices().translate(x, y);
        context.getMatrices().scale(w / imgW, h / imgH);
        context.drawTexture(
                net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED,
                textureId,
                0, 0,
                0, 0,
                imgW, imgH,
                texW, texH,
                color
        );
        context.getMatrices().set(saved);
    }

    private static int clamp255(float v) {
        return Math.max(0, Math.min(255, (int) v));
    }

    private static float easeCubicInOut(float t) {
        return t < 0.5f ? 4.0f * t * t * t : 1.0f - (float) Math.pow(-2.0f * t + 2.0f, 3.0f) / 2.0f;
    }

    private static final class FloatStage {
        float x, y, scaleX, scaleY, opacity, r, g, b;
    }

    private static FloatStage interpolateStage(ModConfig.Stage from, ModConfig.Stage to, float progress) {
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

    private static void renderRealModule(DrawContext context, int cx, int cy, Text displayText,
                                         boolean isDebounceFinal, long elapsed,
                                         long fadeIn, long stay, long fadeOut, long total,
                                         Object configObj, boolean persistent) {
        try {
            HudRenderer.renderRealModuleHUD(context, cx, cy, displayText, isDebounceFinal, elapsed,
                    fadeIn, stay, fadeOut, total, configObj, persistent);
        } catch (Exception e) {
            System.err.println("[BBD/Hud] 领域文字渲染异常：" + e.getMessage());
        }
    }

    /** 播放领域音效（复用全局自定义 ogg 音效播放管线），带领域音效冷却（0=无冷却）。
     *  @return true=已播放或无需播放（空音效/冷却中）；false=音效文件还没下载好，可稍后重试 */
    private static boolean playDomainSound() {
        ModConfig.BiomeSoundConfig snd = currentDomain.soundConfig;
        if (snd == null || snd.selectedSound == null || snd.selectedSound.isEmpty()) return true;

        long now = System.currentTimeMillis();
        Long cooldownUntil = soundCooldownMap.get(currentDomain.id);
        if (cooldownUntil != null) {
            if (cooldownUntil > now) {
                // 冷却未结束：不重复播放
                return true;
            }
            // 已过期的条目移除，避免表无限增长
            soundCooldownMap.remove(currentDomain.id);
        }

        boolean played = false;
        final com.example.darksoulsstylepatch.domain.Domain targetDomain = currentDomain;
        final int cooldownTenths = snd.cooldown;
        try {
            played = HudRenderer.playCustomSound(snd.selectedSound, snd.volume,
                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                            snd.selectedSoundFromLibrary,
                            com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND, snd.selectedSound),
                    snd.soundUploader == null ? "" : snd.soundUploader,
                    () -> {
                        // 冷却只在自然播完时启动（被打断/淡出/退出世界不触发冷却）
                        if (cooldownTenths > 0 && targetDomain != null && targetDomain.id != null) {
                            soundCooldownMap.put(targetDomain.id, System.currentTimeMillis() + cooldownTenths * 100L);
                        }
                    });
        } catch (Exception e) {
            System.err.println("[BBD/Hud] 领域音效播放异常：" + e.getMessage());
        }
        if (!played) {
            // 音效文件还没到位（多人按需下载中）→ 不记冷却、不置"已播放"，下一帧继续重试
            return false;
        }

        return true;
    }
}
