package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.network.DomainPayloads;
import com.example.darksoulsstylepatch.domain.util.DomainNameTexture;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.WorldSavePath;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 领域资源管理（单机版）。
 *
 * 领域引用的自定义文件（字体/背景/音效）在保存领域时从全局 config 目录
 * 复制到存档目录 better-biome-display/ 下，游戏内领域 HUD 实际使用存档内文件；
 * 删除/改名后重算引用计数，清理存档内无引用文件（按内容哈希去重）。
 *
 * 目录结构（存档内）：
 *   <存档>/better-biome-display/
 *     ├─ fonts/
 *     ├─ backgrounds/
 *     └─ sounds/
 *
 * 多人服务器下由服务端统一管理资源（第4步），本类仅用于单机。
 */
public final class DomainResourceManager {

    private DomainResourceManager() {}

    /** 获取当前客户端对应的 IntegratedServer；null 表示不在单机。 */
    public static IntegratedServer getIntegratedServer() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || !mc.isInSingleplayer()) return null;
        return mc.getServer();
    }

    /** 存档内领域资源根目录。 */
    public static File getDomainResourceRoot(IntegratedServer server) {
        Path saveDir = server.getSavePath(WorldSavePath.ROOT);
        return saveDir.resolve("better-biome-display").toFile();
    }

    public static File getDomainFontsDir(IntegratedServer server) {
        return new File(getDomainResourceRoot(server), "fonts");
    }

    public static File getDomainBackgroundsDir(IntegratedServer server) {
        return new File(getDomainResourceRoot(server), "backgrounds");
    }

    public static File getDomainSoundsDir(IntegratedServer server) {
        return new File(getDomainResourceRoot(server), "sounds");
    }

    /** 领域 HUD 实际显示的领域名（空名兜底，与 DomainHudManager 一致）。 */
    public static String domainDisplayName(Domain d) {
        if (d == null || d.name == null || d.name.isEmpty()) return "(未命名)";
        return d.name;
    }

    // ========== 字体贴图（规格四：领域名+字体 → PNG，生成一次 + 幂等） ==========

    /**
     * 领域字体贴图的去重文件名（不含扩展名）：md5(领域名|字体名|分辨率|布局版本)。
     * 文件名包含全部内容参数：改名/换字体/换分辨率 → 文件名变化 → 旧文件被清理、新文件缺失才重新生成。
     */
    private static final String TEXTURE_LAYOUT_VERSION = "3";
    public static String domainTextureName(Domain d) {
        String display = domainDisplayName(d);
        String font = d.textConfig != null && d.textConfig.selectedFont != null
                ? d.textConfig.selectedFont : "默认";
        int res = d.textConfig != null ? d.textConfig.fontResolution : 4;
        // 同名共存：把字体引用的上传者也纳入去重（A 与 B 各自的同名字体 → 各自生成贴图，互不覆盖）
        String uploader = d.textConfig != null && d.textConfig.fontUploader != null ? d.textConfig.fontUploader : "";
        // ⚠️ "来源"也必须进名字：本地字体与资源库字体同名时，切换来源必须换一个新贴图名，
        //    否则生成侧（target.exists() 幂等跳过）会继续沿用上一次来源的旧贴图，
        //    表现为"切到资源库字体后玩家端仍显示成原来的字体"（实测问题）。
        String origin = (d.textConfig != null && resolveLibraryOrigin(d.textConfig.selectedFontFromLibrary,
                DomainPayloads.ResourceType.FONT, font)) ? "L" : "U";
        // 描边宽度也要进名字：否则调了描边不会重新生成贴图（"认旧样子"同款问题）
        int outline = d.textConfig != null ? d.textConfig.outlineWidth : 0;
        return md5Hex(display + "|" + font + "|" + uploader + "|" + origin + "|" + res + "|" + outline
                + "|" + TEXTURE_LAYOUT_VERSION);
    }

    /**
     * 为每个领域生成"领域名+字体"贴图 PNG 并保存到存档 fonts/ 目录。
     * 【幂等】目标文件已存在则跳过，只在贴图缺失时生成——避免每次保存全量重光栅化
     * 累积 native 堆破坏（stb 光栅化越界写）。改名/换字体/换分辨率时文件名变化，
     * 旧文件被下方清理逻辑删除，新文件缺失 → 才会重新生成。
     * 纯 CPU（STB 光栅化 + 纯 Java PNG 编码），零 GL 依赖，可在服务端线程安全调用。
     */
    /**
     * 为每个领域生成"领域名+字体"贴图 PNG 并保存到存档 fonts/ 目录。
     * 【幂等】目标文件已存在则跳过，只在贴图缺失时生成——避免每次保存全量重光栅化
     * 累积 native 堆破坏（stb 光栅化越界写）。改名/换字体/换分辨率时文件名变化，
     * 旧文件被下方清理逻辑删除，新文件缺失 → 才会重新生成。
     * 纯 CPU（STB 光栅化 + 纯 Java PNG 编码），零 GL 依赖，可在服务端线程安全调用。
     *
     * @param fontsDir          贴图输出目录（存档 fonts/）
     * @param uploadedFontsDir  玩家已上传字体的目录（<存档>/better-biome-display/font/），可为 null
     * @param domains           当前所有领域
     * @param referencedNames   所有领域引用的贴图名集合（无引用清理用）
     */
    // ===== 字体贴图生成队列（防高频绘制）=====
    // 规则：
    //  ① 同一张（贴图名 md5 相同 = 参数完全相同）已在队列里 → 不再重复入队；
    //  ② **每 tick 最多生成 1 张**，且两张之间至少间隔 TEX_MIN_INTERVAL_TICKS（≈0.5 秒）——
    //     "一次保存涉及多个领域 / 参数反复变"时不会集中光栅化（那正是 native 堆崩溃的诱因）；
    //  ③ "绘制中不接受新请求 + 画完比对参数"由"**键 = 参数**"自然满足：参数一变就是新键，
    //     正在画的那张画完只会变成"无引用文件"，由 syncFontTextures 的清理逻辑删掉。
    private static final int TEX_MIN_INTERVAL_TICKS = 10;
    private static long texLastGenTick = -10000L;

    private static final class PendingTex {
        final File fontsDir;
        final File fontFile;
        final String display;
        final int resolution;
        final int outline;

        PendingTex(File fontsDir, File fontFile, String display, int resolution, int outline) {
            this.fontsDir = fontsDir;
            this.fontFile = fontFile;
            this.display = display;
            this.resolution = resolution;
            this.outline = outline;
        }
    }

    /** key = 贴图名(md5) → 待生成参数（LinkedHashMap：按入队顺序处理）。 */
    private static final java.util.LinkedHashMap<String, PendingTex> PENDING_FONT_TEXTURES =
            new java.util.LinkedHashMap<>();

    /** 无引用字体贴图的保留时长（10 分钟）：超过才回收，避免"刚画好就被删"。 */
    private static final long FONT_TEXTURE_TTL_MS = 10 * 60 * 1000L;

    /**
     * 本次连接是否已经做过一次"限制模式非资源库缓存清理"。
     * 进服瞬间资源库清单还没到 → 那时不能清（否则会把库文件当非库删掉）；
     * 等清单到达后再补做一次，做完打上这个标记，本次连接不再重复。
     */
    private static volatile boolean restrictCleanupDoneThisSession = false;

    /** 本次会话**已经"随清单到达"清理过**的资源类型（字体/背景/音效各自一次，避免"晚到的清单永远不清"）。 */
    private static final java.util.Set<String> RESTRICT_CLEANED_LIST_TYPES = new java.util.HashSet<>();

    /** [D] 最近一次收到资源库清单的时间（毫秒）。 */
    private static volatile long RESTRICT_LIST_LAST_ARRIVED_MS = 0L;
    /** [D] 两张清单齐了之后，计划执行清理的时间（毫秒；0 = 还没齐）。 */
    private static volatile long RESTRICT_CLEANUP_DUE_MS = 0L;

    /**
     * [D] 由 client tick 调用：图片清单 + 音效清单齐了、且稳定 2 秒 → 执行一次非库缓存清理。
     * 本次进服只做一次（限制模式）；自由模式不调用（不做这类清理）。
     */
    public static void tickRestrictCleanup() {
        if (restrictCleanupDoneThisSession) return;
        long due = RESTRICT_CLEANUP_DUE_MS;
        if (due <= 0) return;
        if (System.currentTimeMillis() - Math.max(RESTRICT_LIST_LAST_ARRIVED_MS, due) < 2000L) return;
        restrictCleanupDoneThisSession = true;
        RESTRICT_CLEANUP_DUE_MS = 0L;
        try {
            cleanNonLibraryCacheFiles();
        } catch (Exception ignored) {
        }
    }

    /**
     * "未引用字体贴图清理"的待办标记：进服时若**领域数据还没同步**（引用集合为空）就挂起，
     * 等领域数据到手后（tick 里）自动补做一次 —— 与"限制模式非库清理等清单"同一套思路。
     */
    private static volatile boolean pendingUnreferencedTextureCleanup = false;

    /**
     * 本次进服"未引用字体贴图清理"**是否已经真正跑过一次**。
     * 领域清单会在"创建/编辑/删除领域"时反复全量推送 ✗，不能每来一份就清一次 ✗；
     * 退出世界（resetServerSession）时重置 ✔。
     */
    private static volatile boolean unreferencedCleanupDoneThisSession = false;

    /**
     * 限制模式"首次进服"的领域资源屏蔽：从进服到"资源库清单到达 + 清理完成"之间，
     * **不加载任何领域方面的文件引用**（避免自由模式留下的、可能让客户端崩的文件在清理前被用到）；
     * 清理一完成就解除，随后照常按当前所在领域显示 HUD。
     */
    private static volatile boolean domainResourceBlockedForRestrictFirstJoin = false;
    private static volatile long domainResourceBlockStartMs = 0L;
    /** 屏蔽最长时长（毫秒）：清单迟迟不到/清理很慢时，**8 秒强制解除**，避免领域 HUD 一直不出。 */
    private static final long DOMAIN_RESOURCE_BLOCK_MAX_MS = 8000L;

    /** 进服时开始屏蔽（清理完成时解除；或 8 秒超时自动解除）。 */
    public static void blockDomainResourcesUntilCleanup() {
        domainResourceBlockedForRestrictFirstJoin = true;
        domainResourceBlockStartMs = System.currentTimeMillis();
        sendBar("领域资源整理中…（最多 8 秒）");
    }

    /** 解除屏蔽（清单到达 + 清理完成时调用）。 */
    public static void clearDomainResourceBlock() {
        if (domainResourceBlockedForRestrictFirstJoin) {
            sendBar("领域资源已就绪");
        }
        domainResourceBlockedForRestrictFirstJoin = false;
        domainResourceBlockStartMs = 0L;
    }

    /** 行动栏提示（领域资源"绘制/传输/整理"状态用；不刷聊天框）。 */
    private static void sendBar(String msg) {
        try {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc != null && mc.player != null) {
                mc.player.sendMessage(net.minecraft.text.Text.literal(msg), true);
            }
        } catch (Exception ignored) {
        }
    }

    /** 是否正处于"进服后的领域资源屏蔽期"（含 8 秒超时兜底）。 */
    public static boolean isDomainResourceBlocked() {
        if (!domainResourceBlockedForRestrictFirstJoin) return false;
        if (System.currentTimeMillis() - domainResourceBlockStartMs >= DOMAIN_RESOURCE_BLOCK_MAX_MS) {
            clearDomainResourceBlock();
            return false;
        }
        return true;
    }

    /**
     * 排队生成一张领域名贴图。
     * **已有同名文件（= 该领域参数没变）→ 直接忽略，不重复绘制**（玩家端也就不用重复下载）。
     */
    public static void enqueueFontTexture(String texName, File fontsDir, File fontFile, String display,
                                          int resolution, int outline) {
        if (texName == null || texName.isEmpty() || fontsDir == null || fontFile == null) return;
        synchronized (PENDING_FONT_TEXTURES) {
            if (PENDING_FONT_TEXTURES.containsKey(texName)) return;
            if (new File(fontsDir, texName + ".png").exists()) return;
            PENDING_FONT_TEXTURES.put(texName, new PendingTex(fontsDir, fontFile, display, resolution, outline));
        }
    }

    /**
     * 为一个领域安排"领域名+字体"贴图生成（找到字体文件 → 入队；找不到/字体非法 → 记日志并跳过）。
     * 抽出来是为了让"保存/删除时全量同步"和"服务端按需补画"共用同一套字体来源解析规则。
     *
     * @return true = 已存在或已入队；false = 没安排（字体缺失/非法等）
     */
    private static boolean enqueueForDomain(File fontsDir, File uploadedFontsDir, File serverLibFontsDir,
                                            java.util.Map<String, File> uploadedFontFiles, Domain d) {
        if (d == null || d.textConfig == null) return false;
        String fontName = d.textConfig.selectedFont;
        if (fontName == null || fontName.isEmpty() || "默认".equals(fontName)) return false;
        String texName = domainTextureName(d);
        if (new File(fontsDir, texName + ".png").exists()) return true; // 幂等：已存在

        // 按"来源"选择字体：资源库来源只取 server_lib；本地来源只取玩家上传目录/客户端本地，
        // 绝不回退到 server_lib（否则同名时会把本地字体错误地显示成资源库字体）。
        // 旧数据未记录来源（null）→ 沿用旧行为：server_lib 有同名文件即视为资源库来源，不破坏旧领域。
        Boolean explicitOrigin = d.textConfig.selectedFontFromLibrary;
        boolean fromLibrary = explicitOrigin != null
                ? explicitOrigin
                : (serverLibFontsDir != null && findLibFont(serverLibFontsDir, fontName) != null);
        String uploader = d.textConfig.fontUploader == null ? "" : d.textConfig.fontUploader;
        File fontFile = null;
        if (fromLibrary) {
            // 资源库来源：只从 server_lib 取（限制模式下玩家不传字体，用库字体生成贴图）
            if (serverLibFontsDir != null) fontFile = findLibFont(serverLibFontsDir, fontName);
        } else {
            // 本地来源：优先"该引用上传者名下"的字体文件（同名共存：A/B 各自的"仿宋"各生成各的贴图）；
            // 旧数据（无上传者）退回"按名字取最新"；单机/局域网房主再兜底客户端本地字体库
            if (uploadedFontFiles != null && !uploader.isEmpty()) {
                fontFile = uploadedFontFiles.get(fontName + "|" + uploader);
            }
            if (fontFile == null && uploader.isEmpty() && uploadedFontsDir != null) {
                fontFile = findUploadedFont(uploadedFontsDir, fontName);
            }
            if (fontFile == null) {
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc != null) fontFile = findClientResource(DomainPayloads.ResourceType.FONT, fontName, false, "");
            }
        }
        if (fontFile == null) {
            // 诊断日志：贴图生不出来最常见的原因就是"找不到字体文件"（以前这里是静默 continue，日志里查不到）
            File[] uploadedList = uploadedFontsDir == null ? null : uploadedFontsDir.listFiles();
            System.err.println("[BBD] 贴图生成跳过（找不到字体文件）：领域=\"" + domainDisplayName(d) + "\" 字体=\""
                    + fontName + "\" 来源=" + (fromLibrary ? "资源库" : "本地")
                    + " 上传者=" + (uploader.isEmpty() ? "无" : uploader)
                    + " 库目录=" + (serverLibFontsDir == null ? "null" : serverLibFontsDir.getAbsolutePath())
                    + "(存在=" + (serverLibFontsDir != null && serverLibFontsDir.isDirectory()) + ")"
                    + " 上传字体文件数=" + (uploadedList == null ? -1 : uploadedList.length));
            return false;
        }
        // 结构预校验：畸形字体在原生光栅化（stb）时可能越界崩进程，**服务端也会中招**（保存领域时生成贴图），
        // 所以这里先拦一道；不合法就跳过（该领域回退默认字体的贴图行为）
        if (!com.example.darksoulsstylepatch.config.ResourceValidator.isFontUsable(fontFile)) {
            System.err.println("[BBD] 领域字体结构非法，跳过贴图生成（回退默认字体）：" + fontFile.getName());
            return false;
        }

        // **不在这里立即光栅化** → 入队，由服务端 tick 驱动（每 tick 最多 1 张、间隔 ≥0.5s）。
        enqueueFontTexture(texName, fontsDir, fontFile, domainDisplayName(d),
                d.textConfig.fontResolution, d.textConfig.outlineWidth);
        // [G] 高频细节 → 默认不打（排查时 -Dbbd.debug=true 打开）
        com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 贴图已入队：领域=\"" + domainDisplayName(d) + "\" 字体=" + fontName
                + " res=" + d.textConfig.fontResolution + " outline=" + d.textConfig.outlineWidth
                + " 来源=" + (fromLibrary ? "资源库" : "本地") + " 当前队列=" + pendingFontTextureCount());
        return true;
    }

    /**
     * 服务端按需补画（规格四：**用字体就现画**）：按"贴图名(md5)"反查领域 → 现安排生成。
     * 场景：客户端请求了一张服务端没有的字体贴图（限制模式清理过 / 旧数据 / 从未生成）
     * → 不直接回"没有"，而是补画一张；客户端收到"暂缺"后会自动重试（每秒一次、最多 8 次）即可拿到。
     *
     * @return true = 已存在或已安排生成；false = 没匹配到领域（例如"还没保存的新参数"）
     */
    // ⚠️ 下面这个"给定参数"的贴图名必须与 domainTextureName(Domain) 用同一套公式（同一 md5 才能对上）
    public static String textureNameFor(String display, String font, String uploader, boolean fromLibrary,
                                        int resolution, int outline) {
        String origin = fromLibrary ? "L" : "U";
        return md5Hex(display + "|" + font + "|" + (uploader == null ? "" : uploader) + "|" + origin + "|"
                + resolution + "|" + outline + "|" + TEXTURE_LAYOUT_VERSION);
    }

    /** 预览贴图"正在画"的状态：玩家 → 正在画的那张贴图名（同一玩家同一时刻只有一张在画）。 */
    private static final java.util.Map<java.util.UUID, String> PREVIEW_INFLIGHT = new java.util.HashMap<>();
    /** 预览贴图"谁要的"：贴图名 → 发起请求的玩家（画好后**只发给他**，不广播）。 */
    private static final java.util.Map<String, java.util.UUID> PREVIEW_REQUESTER = new java.util.HashMap<>();
    /** 已经"按需发出去"的预览贴图（避免重复发送）。 */
    private static final java.util.Set<String> PREVIEW_PUSHED = new java.util.HashSet<>();

    /** 供服务端 tick 用：当前"有请求者、还没发出去"的预览贴图（贴图名 → 请求者）。 */
    public static java.util.Map<String, java.util.UUID> previewRequesters() {
        synchronized (PENDING_FONT_TEXTURES) {
            java.util.Map<String, java.util.UUID> out = new java.util.HashMap<>(PREVIEW_REQUESTER);
            for (String pushed : PREVIEW_PUSHED) {
                out.remove(pushed);
            }
            return out;
        }
    }

    /** 标记某张预览贴图已经按需发给请求者了。 */
    public static void markPreviewPushed(String texName) {
        if (texName == null || texName.isEmpty()) return;
        synchronized (PENDING_FONT_TEXTURES) {
            PREVIEW_PUSHED.add(texName);
        }
    }
    /** 预览贴图"最新一次请求"的完整参数：当前这张画完后比对，不一致就再画一次（**不是顶掉、不是丢弃**）。 */
    private static final java.util.Map<java.util.UUID, PreviewReq> PREVIEW_LATEST = new java.util.HashMap<>();

    /** "最新一次请求"的完整参数（等当前这张画完后复检用）。 */
    private static final class PreviewReq {
        final String texName;
        final PendingTex tex;
        PreviewReq(String texName, PendingTex tex) {
            this.texName = texName;
            this.tex = tex;
        }
    }

    /**
     * 服务端安排一张"预览用"贴图 —— **防高频设计（按你定的）**：
     * 1) 该玩家**正在画**的时候 → **不受理新请求**，只把"最新参数"记下来；
     * 2) 当前这张**画完**后 → 比对最新参数：与刚画完的不一致 → **再画一次最新那张**。
     * （没有"顶掉前面请求"这回事，也不是丢弃；全服仍是**一张一张排队**。）
     */
    public static void enqueuePreviewFontTexture(String texName, File fontsDir, File fontFile, String display,
                                                 int resolution, int outline, java.util.UUID requester) {
        if (texName == null || texName.isEmpty() || fontsDir == null || fontFile == null) return;
        PendingTex task = new PendingTex(fontsDir, fontFile, display, resolution, outline);
        boolean enqueued = false;
        synchronized (PENDING_FONT_TEXTURES) {
            if (requester != null) {
                if (PREVIEW_INFLIGHT.containsKey(requester)) {
                    // 正在画 → 不受理，只记最新参数（等画完复检）
                    PREVIEW_LATEST.put(requester, new PreviewReq(texName, task));
                    return;
                }
                PREVIEW_INFLIGHT.put(requester, texName);
                PREVIEW_LATEST.remove(requester);
                // 记住"这张是谁要的"：画好后**只发给他**
                PREVIEW_REQUESTER.put(texName, requester);
            }
            // 已经有这张图 / 已经在队列里 → 不必再画，该玩家立刻空闲
            if (new File(fontsDir, texName + ".png").exists() || PENDING_FONT_TEXTURES.containsKey(texName)) {
                if (requester != null) PREVIEW_INFLIGHT.remove(requester);
                return;
            }
            PENDING_FONT_TEXTURES.put(texName, task);
            enqueued = true;
        }
        if (enqueued) {
            // [G] 高频细节 → 默认不打（排查时 -Dbbd.debug=true 打开）
            com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 预览贴图已入队：领域=\"" + display + "\" res=" + resolution + " outline=" + outline
                    + " 当前队列=" + pendingFontTextureCount());
        }
    }

    /**
     * 客户端：请求/下载一张指定名字的字体贴图（缺失才请求；服务端没有会**现画**，之后重试即可拿到）。
     * 预览（还没保存的参数）与进入领域都用它。
     */
    public static void ensureFontTexture(String texName) {
        if (texName == null || texName.isEmpty()) return;
        ensureOne(DomainPayloads.ResourceType.FONT_TEXTURE, texName, "", false);
    }

    /**
     * **领域清单到达**（DomainManager.replaceAll 时调用）：补做进服时因"领域数据未同步"而挂起的
     * "未引用字体贴图清理"。与"是否进入领域"**无关**；**每次进服只做这一次**（退出世界后状态重置）。
     */
    public static void onDomainListArrived(java.util.List<Domain> domains) {
        // 本会话"领域清单已到"的标记：没这个标记前**绝不做**"未引用贴图清理"
        // （否则刚进服/清单还没同步时，会把"其实被引用的"贴图全当未引用删掉）
        domainListSyncedThisSession = true;
        // **每次进服只做一次**：清单会在"创建/编辑/删除领域"后被反复全量推送 ✗
        if (unreferencedCleanupDoneThisSession) return;
        if (!pendingUnreferencedTextureCleanup) return;
        try {
            cleanUnreferencedFontTextureCache();
            // 真正清完（引用集合已齐、不是"再挂起"）才记账 ✔
            if (!pendingUnreferencedTextureCleanup) {
                unreferencedCleanupDoneThisSession = true;
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 本次进服"打开领域设置界面按需补齐资源"是否已经做过一轮 —— **只做一轮**，之后不再常驻占用性能；
     * 退出世界（resetServerSession）时重置。
     */
    private static volatile boolean domainSettingsEnsureDone = false;

    /**
     * 本次会话是否已经**从本服收到过领域清单**。
     * 没有它之前一律不做"未引用字体贴图清理" —— 实测过：清单还没同步就清理，
     * 会把"正在被引用的"贴图也当成未引用**全部删掉**（重启后缓存全空就是这个原因）。
     */
    private static volatile boolean domainListSyncedThisSession = false;

    public static boolean isDomainSettingsEnsureDone() {
        return domainSettingsEnsureDone;
    }

    public static void markDomainSettingsEnsureDone() {
        domainSettingsEnsureDone = true;
    }

    /** 设置界面**切换领域**时调用：让"按需补齐"对新选中的领域再跑一轮（仍遵循本次进服一轮的规则）。 */
    public static void requestDomainSettingsEnsureForNewDomain() {
        domainSettingsEnsureDone = false;
    }

    public static boolean enqueueMissingFontTexture(File fontsDir, File uploadedFontsDir, File serverLibFontsDir,
                                                    java.util.Map<String, File> uploadedFontFiles,
                                                    List<Domain> domains, String texName) {
        if (fontsDir == null || texName == null || texName.isEmpty() || domains == null) return false;
        try {
            Files.createDirectories(fontsDir.toPath());
        } catch (IOException e) {
            return false;
        }
        if (new File(fontsDir, texName + ".png").exists()) return true;
        for (Domain d : domains) {
            if (d == null || d.textConfig == null) continue;
            if (!texName.equals(domainTextureName(d))) continue;
            return enqueueForDomain(fontsDir, uploadedFontsDir, serverLibFontsDir, uploadedFontFiles, d);
        }
        return false;
    }

    /**
     * 服务端每 tick 调用：**每 tick 最多生成 1 张**，且与上一张至少间隔 {@link #TEX_MIN_INTERVAL_TICKS} tick。
     * 没有待生成任务时几乎零开销（一次空判断）。
     */
    public static void tickPendingFontTextures() {
        final String key;
        final PendingTex task;
        synchronized (PENDING_FONT_TEXTURES) {
            if (PENDING_FONT_TEXTURES.isEmpty()) return;
            long nowTick = System.currentTimeMillis() / 50L; // 近似 tick 计数（节流用，无需 ServerWorld）
            if (nowTick - texLastGenTick < TEX_MIN_INTERVAL_TICKS) return;
            java.util.Iterator<java.util.Map.Entry<String, PendingTex>> it = PENDING_FONT_TEXTURES.entrySet().iterator();
            java.util.Map.Entry<String, PendingTex> e = it.next();
            key = e.getKey();
            task = e.getValue();
            it.remove();
            texLastGenTick = nowTick;
        }
        try {
            File target = new File(task.fontsDir, key + ".png");
            if (target.exists()) return; // 排队期间已经生成过（同一张）→ 不重复画
            long t0Nanos = System.nanoTime();
            byte[] png = DomainNameTexture.renderToPng(task.display, task.fontFile, task.resolution, task.outline);
            long costMs = (System.nanoTime() - t0Nanos) / 1_000_000L;
            if (png == null) {
                System.err.println("[BBD] 生成领域名贴图失败（空结果）：name=" + task.display
                        + " res=" + task.resolution + " outline=" + task.outline + " 耗时=" + costMs + "ms");
                return;
            }
            java.nio.file.Files.write(target.toPath(), png);
            // 该玩家这一张画完了 → 释放；若期间他又改过参数（最新参数 ≠ 刚画完的这张）→ **再画一次最新那张**
            synchronized (PENDING_FONT_TEXTURES) {
                java.util.UUID owner = null;
                java.util.Iterator<java.util.Map.Entry<java.util.UUID, String>> itInflight =
                        PREVIEW_INFLIGHT.entrySet().iterator();
                while (itInflight.hasNext()) {
                    java.util.Map.Entry<java.util.UUID, String> en = itInflight.next();
                    if (key.equals(en.getValue())) {
                        owner = en.getKey();
                        itInflight.remove();
                        break;
                    }
                }
                if (owner != null) {
                    PreviewReq latest = PREVIEW_LATEST.remove(owner);
                    if (latest != null && !latest.texName.equals(key)) {
                        PREVIEW_INFLIGHT.put(owner, latest.texName);
                        PREVIEW_REQUESTER.put(latest.texName, owner); // 这张最新参数也是他要的 → 画好发给他
                        PENDING_FONT_TEXTURES.putIfAbsent(latest.texName, latest.tex);
                        System.out.println("[BBD] 预览参数已变化 → 紧接着再画最新一张：" + latest.texName);
                    }
                }
            }
            // 耗时日志：用于判断"队列要不要加厨师、限流数值取多少"（当前每 tick 最多 1 张、间隔 ≥0.5s）
            System.out.println("[BBD] 生成领域名贴图：name=" + task.display + " res=" + task.resolution
                    + " outline=" + task.outline + " key=" + key + " 耗时=" + costMs + "ms");
        } catch (Exception e) {
            System.err.println("[BBD] 生成领域名贴图失败：" + e.getMessage());
        }
    }

    /**
     * 本地是否已有该领域的领域名贴图文件（用于"预热"判断）。
     * 没有文件的领域不预热：提前解密会失败并被标记成"永久失败"，反而更糟。
     */
    public static boolean hasLocalFontTexture(Domain domain) {
        if (domain == null || domain.textConfig == null) return false;
        try {
            File f = findClientResource(DomainPayloads.ResourceType.FONT_TEXTURE,
                    domainTextureName(domain), false, "");
            return f != null && f.isFile();
        } catch (Exception e) {
            return false;
        }
    }

    /** 待生成的贴图数量（调试/日志用）。 */
    public static int pendingFontTextureCount() {
        synchronized (PENDING_FONT_TEXTURES) {
            return PENDING_FONT_TEXTURES.size();
        }
    }

    public static void syncFontTextures(File fontsDir, File uploadedFontsDir, File serverLibFontsDir, List<Domain> domains, Set<String> referencedNames) {
        syncFontTextures(fontsDir, uploadedFontsDir, serverLibFontsDir, domains, referencedNames, null);
    }

    /**
     * 同上，额外接收"上传者 → 字体文件"映射（同名共存：按 (字体名+上传者) 精确取该引用的字体文件）。
     * @param uploadedFontFiles key = "字体名|上传者UUID" → 服务端已上传字体文件；null=旧行为
     */
    public static void syncFontTextures(File fontsDir, File uploadedFontsDir, File serverLibFontsDir, List<Domain> domains, Set<String> referencedNames,
                                        java.util.Map<String, File> uploadedFontFiles) {
        syncFontTextures(fontsDir, uploadedFontsDir, serverLibFontsDir, domains, referencedNames, uploadedFontFiles, true);
    }

    /**
     * @param cleanup true=顺便清理无引用文件；false=只补画。
     *
     * 服务端调用时要传 false：贴图目录是**所有维度共用**的，
     * 按"当前维度"清理会把别的维度的贴图误删（表现为"明明有缓存却要重画"）。
     * 清理应当由调用方拿**所有维度的引用集合**单独做一次。
     */
    public static void syncFontTextures(File fontsDir, File uploadedFontsDir, File serverLibFontsDir, List<Domain> domains, Set<String> referencedNames,
                                        java.util.Map<String, File> uploadedFontFiles, boolean cleanup) {
        if (fontsDir == null) return;
        try {
            Files.createDirectories(fontsDir.toPath());
        } catch (IOException e) {
            System.err.println("[BBD] 创建字体贴图目录失败：" + e.getMessage());
            return;
        }

        for (Domain d : domains) {
            enqueueForDomain(fontsDir, uploadedFontsDir, serverLibFontsDir, uploadedFontFiles, d);
        }

        if (!cleanup) return;

        // 清理存档 fonts/ 中不再被引用的文件（含旧 TTF、失效贴图）。
        // 兼容两种贴图文件名格式："名字"（本机 syncFontTextures 生成）与"名字__哈希"（玩家上传），
        // 避免把玩家上传的贴图误判为无引用而删除。
        File[] files = fontsDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) continue;
                String baseName = stripExt(f.getName());
                boolean referenced = referencedNames.contains(baseName);
                if (!referenced) {
                    for (String name : referencedNames) {
                        if (baseName.startsWith(name + "__")) {
                            referenced = true;
                            break;
                        }
                    }
                }
                if (!referenced) {
                    // **创建超过 10 分钟**才删（无引用 + 超过 TTL）：给玩家端下载、其他玩家按需请求留出窗口；
                    // 服务端不长期囤预览贴图，但也不会"刚画好就被删"。
                    if (System.currentTimeMillis() - f.lastModified() < FONT_TEXTURE_TTL_MS) continue;
                    try {
                        Files.deleteIfExists(f.toPath());
                    } catch (IOException e) {
                        System.err.println("[BBD] 清理字体贴图失败：" + f.getName() + " -> " + e.getMessage());
                    }
                }
            }
        }
    }

    /** 收集所有领域引用的字体贴图文件名（不含扩展名）。 */
    public static Set<String> collectFontTextureNames(List<Domain> domains) {
        Set<String> names = new HashSet<>();
        for (Domain d : domains) {
            if (d == null || d.textConfig == null) continue;
            if (d.textConfig.selectedFont == null || d.textConfig.selectedFont.isEmpty()
                    || "默认".equals(d.textConfig.selectedFont)) continue;
            names.add(domainTextureName(d));
            // [防误删] 贴图名里有一位"来源位(L/U)"：**旧领域**（没记来源标记的）上，
            // 客户端按"资源库清单"推断、服务端推断不出来 → 两端算出的名字不同 →
            // 已保存、正在用的那张会被判成"无引用"，10 分钟后删掉（表现就是"明明有却暂缺"✗）。
            // 这里把**两种来源位都算作被引用** ✔（顶多多留一张，绝不误删正在用的 ✔）。
            try {
                String font = d.textConfig.selectedFont;
                String display = domainDisplayName(d);
                String uploader = d.textConfig.fontUploader == null ? "" : d.textConfig.fontUploader;
                boolean origin = resolveLibraryOrigin(d.textConfig.selectedFontFromLibrary,
                        DomainPayloads.ResourceType.FONT, font);
                names.add(textureNameFor(display, font, uploader, !origin,
                        d.textConfig.fontResolution, d.textConfig.outlineWidth));
            } catch (Exception ignored) {
            }
        }
        return names;
    }

    private static String md5Hex(String input) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("MD5");
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    /** 字节内容的 md5 十六进制（小写；失败返回 ""）。 */
    public static String md5Hex(byte[] data) {
        if (data == null) return "";
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("MD5");
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest(data)) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 文件内容的 md5 十六进制（小写；不存在/读取失败返回 ""）。 */
    public static String md5OfFile(File f) {
        if (f == null || !f.isFile()) return "";
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("MD5");
            try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    digest.update(buf, 0, n);
                }
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String stripExt(String name) {
        int idx = name.lastIndexOf('.');
        return idx > 0 ? name.substring(0, idx) : name;
    }

    // ========== 客户端本地缓存（多人按需下载的资源） ==========
    // 位置：<run>/config/better-biome-display/cache/<服务器标识>/{fonts,backgrounds,sounds}/<逻辑名>.<ext>
    // 【按服务器隔离】同一逻辑名（如"字体A"）在不同服务器上可能是完全不同的内容，
    // 若共用同一个缓存目录会互相覆盖导致串号（进 A 服显示 B 服的文件），故每台服务器一个子目录：
    //   多人服务器：server_<清洗后的服务器地址>（同一地址多次进入复用，跨存档/跨会话复用）
    //   单机/局域网房主：local（兜底；本机资源本就在存档目录内，缓存目录仅作兜底）
    //   尚未连接（如主菜单）：unknown
    // 注意：类型子目录用复数命名（fonts/backgrounds/sounds），与全局 config 目录保持一致。

    /** 当前会话的服务器缓存标识（null 表示尚未计算；由 onServerChanged/懒计算填充）。 */
    private static String currentServerKey = null;

    /**
     * 单机 / 局域网房主用的缓存标识。这一份是**房主自己的资源缓存**
     * （`config/better-biome-display/cache/local/…`），按需求**不做任何"按时间"的清理** ✗（见 cleanupExpiredCache）。
     */
    public static final String SERVER_KEY_LOCAL = "local";

    /**
     * 当前服务器的缓存标识（用于隔离不同服务器的资源缓存）。
     * - 多人服务器：server_<清洗后的服务器地址>（同地址复用同一目录）
     * - 单机 / 局域网房主：local（兜底）
     * - 其它（尚未连接服务器）：unknown
     */
    public static String getServerCacheKey() {
        if (currentServerKey == null) {
            currentServerKey = computeServerCacheKey();
            migrateLanCacheDir(currentServerKey);
        }
        return currentServerKey;
    }

    /** 是否是内网/本机地址（这些地址的端口每次开服都变，适合只按 IP 隔离）。 */
    private static boolean isPrivateOrLoopbackHost(String host) {
        if (host == null || host.isEmpty()) return false;
        if ("localhost".equals(host) || "::1".equals(host) || "0:0:0:0:0:0:0:1".equals(host)) return true;
        if (host.startsWith("127.")) return true;
        String[] p = host.split("\\.");
        if (p.length == 4) {
            try {
                int a = Integer.parseInt(p[0]);
                int b = Integer.parseInt(p[1]);
                if (a == 10) return true;                       // 10.x.x.x
                if (a == 192 && b == 168) return true;          // 192.168.x.x
                if (a == 172 && b >= 16 && b <= 31) return true; // 172.16~31.x.x
                if (a == 169 && b == 254) return true;          // 链路本地
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    /**
     * 局域网缓存目录兼容：把旧的 "server_&lt;ip&gt;_&lt;端口&gt;" 目录直接改名成稳定的 "lan_&lt;ip&gt;"，
     * 这样本次开服就能复用上次下载的缓存（旧目录不再堆积）。
     */
    private static void migrateLanCacheDir(String newKey) {
        try {
            if (newKey == null || !newKey.startsWith("lan_")) return;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null) return;
            File cacheRoot = new File(mc.runDirectory, "config/better-biome-display/cache");
            File target = new File(cacheRoot, newKey);
            if (target.exists()) return; // 已经是新目录，无需迁移
            String ip = newKey.substring("lan_".length());
            File[] dirs = cacheRoot.listFiles();
            if (dirs == null) return;
            File newest = null;
            for (File d : dirs) {
                if (!d.isDirectory()) continue;
                if (d.getName().startsWith("server_" + ip + "_")) {
                    if (newest == null || d.lastModified() > newest.lastModified()) newest = d;
                }
            }
            if (newest != null && newest.renameTo(target)) {
                System.out.println("[BBD] 局域网缓存目录已复用：" + newest.getName() + " -> " + newKey);
            }
        } catch (Exception ignored) {
        }
    }

    private static String computeServerCacheKey() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return "unknown";
        // 多人：按服务器地址隔离。
        // 注意：局域网/本机地址的端口每次开服都会变 —— 若按"地址+端口"隔离，
        // 每开一次服就会新建一个缓存目录、并且要重新下载一遍。
        // 所以内网地址**只按 IP** 隔离（目录稳定、可复用），公网地址仍按"地址+端口"。
        net.minecraft.client.network.ServerInfo info = mc.getCurrentServerEntry();
        if (info != null && info.address != null && !info.address.trim().isEmpty()) {
            String addr = info.address.trim().toLowerCase(java.util.Locale.ROOT);
            String host = addr;
            int colon = addr.lastIndexOf(':');
            if (colon > 0 && addr.indexOf(':') == colon) host = addr.substring(0, colon); // 去掉端口（IPv6 不处理）
            if (isPrivateOrLoopbackHost(host)) {
                String safeIp = safeFileComponent(host);
                if (safeIp.isEmpty()) safeIp = "lan";
                if (safeIp.length() > 64) safeIp = safeIp.substring(0, 64);
                return "lan_" + safeIp;
            }
            String safe = safeFileComponent(addr);
            if (safe.isEmpty()) safe = "server";
            if (safe.length() > 64) safe = safe.substring(0, 64);
            return "server_" + safe;
        }
        // 单机 / 局域网房主（整合服务端）：本机资源来自存档，缓存目录统一兜底
        if (mc.getServer() != null) return SERVER_KEY_LOCAL;
        return "unknown";
    }

    /** 目录名安全化：只保留 [a-zA-Z0-9._-]，其余替换为 '_'（防路径穿越与非法目录字符）。 */
    private static String safeFileComponent(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == '_') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.toString();
    }

    /**
     * 进入/退出世界时调用：服务器切换 → 清空"按服务器隔离"的内存状态，
     * 避免上一台服务器的资源库清单/请求记录/下载缓冲影响新服务器。
     * （缓存文件本身已按服务器目录隔离，无需删除。）
     */
    public static void onServerChanged() {
        String key = computeServerCacheKey();
        migrateLanCacheDir(key); // 局域网：复用上次的缓存目录（把旧的带端口目录改名过来）
        if (!key.equals(currentServerKey)) {
            System.out.println("[BBD] 服务器切换：" + currentServerKey + " -> " + key + "（清理资源内存态）");
            currentServerKey = key;
            clearServerScopedState();
            // 进服：**先只挂起**"未引用字体贴图清理"，等**拿到本服领域清单之后**再真正执行。
            // （"先清一次、拿到清单再补清"是错的：第一次清的时候清单还没到，判断不准，会把
            //   "其实正在被引用的"贴图也当成未引用删掉 —— 重启后缓存全空就是这个原因。）
            pendingUnreferencedTextureCleanup = true;
            // 进服后到"清单到达 + 清理完成"（或 8 秒超时）之前：屏蔽"领域方面"的文件引用
            blockDomainResourcesUntilCleanup();
        }
    }

    /**
     * 进服时调用：清掉本服缓存里**没有任何领域引用**的字体贴图（规格四的客户端侧回收）。
     * 与"限制模式清非库缓存"不同：这里**只动字体贴图**，且**只删没被引用的**，正在用的都保留。
     * @return 删除的文件数
     */
    public static int cleanUnreferencedFontTextureCache() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return 0;
        // 领域清单还没从本服收到 → **不做**（挂起为待办，等清单到达后补做一次）。
        // 否则会把"其实正在被引用的"贴图全当未引用删光（重启后缓存全空就是这个原因）。
        if (!domainListSyncedThisSession) {
            pendingUnreferencedTextureCleanup = true;
            return 0;
        }
        java.util.Set<String> referenced = new java.util.HashSet<>();
        try {
            for (Domain d : com.example.darksoulsstylepatch.domain.client.DomainManager.getAll()) {
                // 该领域**所有参数版本**的贴图都算"被引用"（只算当前参数那一张会误删同领域的其它版本）
                collectDomainTextureNames(d, referenced);
            }
        } catch (Exception ignored) {
        }
        // 领域数据为空（服务器确实没有领域）→ 不删，挂起等下次
        if (referenced.isEmpty()) {
            pendingUnreferencedTextureCleanup = true;
            return 0;
        }
        File dir = getCacheDir(mc, DomainPayloads.ResourceType.FONT_TEXTURE);
        File[] files = dir.listFiles();
        if (files == null) return 0;
        // ⚠ 这个目录和"字体文件(FONT)"是**共用**的（都是 cache/<服>/fonts ✗）：
        //   只认"字体贴图"（.png 且文件名是 32 位十六进制 md5），**绝不碰 .otf 字体文件** ✗ ——
        //   否则会把玩家正在用的本地字体文件当"无引用贴图"删掉 → 领域 HUD 走着走着掉回默认字体 ✗。
        java.util.List<File> textureFiles = new java.util.ArrayList<>();
        java.util.List<File> candidates = new java.util.ArrayList<>();
        for (File f : files) {
            if (!f.isFile()) continue;
            String name = f.getName();
            if (!name.endsWith(".png")) continue;
            String base = cacheBaseName(name, DomainPayloads.ResourceType.FONT_TEXTURE);
            if (!isTextureFileName(base)) continue;
            textureFiles.add(f);
            if (referenced.contains(base)) continue; // 还在用 → 保留
            if (referenced.contains(cacheLogicalName(name, DomainPayloads.ResourceType.FONT_TEXTURE))) continue;
            candidates.add(f);
        }
        // 安全阀：**一次清理绝不允许把目录里的贴图全删光** ✗
        // （引用集合万一还没算全，宁可这次不清 —— 你要的是"别再有概率被全清理"✔）
        if (!textureFiles.isEmpty() && candidates.size() >= textureFiles.size()) {
            System.err.println("[BBD] 进服清理：本次会把全部字体贴图删光，已跳过（引用集合可能还没齐）");
            pendingUnreferencedTextureCleanup = true;
            return 0;
        }
        int deleted = 0;
        for (File f : candidates) {
            try {
                java.nio.file.Files.deleteIfExists(f.toPath());
                deleted++;
            } catch (IOException ignored) {
            }
        }
        pendingUnreferencedTextureCleanup = false;
        if (deleted > 0) {
            System.out.println("[BBD] 进服清理：已删除无引用的字体贴图缓存 " + deleted + " 个（正在引用的保留）");
        }
        return deleted;
    }

    /** 文件名是否形如"领域名贴图"（32 位十六进制 md5）。用于把"字体贴图"和"字体文件"区分开。 */
    private static boolean isTextureFileName(String base) {
        if (base == null || base.length() != 32) return false;
        for (int i = 0; i < 32; i++) {
            char c = base.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    /**
     * 收集某领域"身份"（领域名 + 字体 + 上传者 + 来源）下 **所有参数版本** 的贴图名
     * （清晰度 1~20 × 描边 0~10）。
     * 用途：判断"这个领域用到的贴图"时**不能只算当前参数那一张** —— 参数改过、或清单刚到时
     * 参数还没同步，就会把同一领域的其它版本误判成"无人引用"而删掉（重启后缓存全空就是这个原因）。
     */
    private static void collectDomainTextureNames(Domain d, java.util.Set<String> out) {
        if (d == null || d.textConfig == null || out == null) return;
        String font = d.textConfig.selectedFont;
        if (font == null || font.isEmpty() || "默认".equals(font)) return;
        String display = domainDisplayName(d);
        String uploader = d.textConfig.fontUploader == null ? "" : d.textConfig.fontUploader;
        boolean fromLibrary = resolveLibraryOrigin(d.textConfig.selectedFontFromLibrary,
                DomainPayloads.ResourceType.FONT, font);
        // ⚠ 贴图名里的 origin 位（L/U）取决于"是不是资源库字体"：
        //   旧领域没记录来源时，**资源库清单还没拉到时客户端算 L、服务端算 U**（或反过来）✗，
        //   算出的名字和磁盘上的完全不同 → 整目录都被当"无引用"删光 ✗（就是"有概率被全清理"✔）。
        //   这里**两种 origin 都算作被引用** ✔（多留几张无所谓 ✗，绝不会误删 ✔）。
        boolean[] origins = new boolean[] { fromLibrary, !fromLibrary };
        for (int res = 1; res <= 20; res++) {
            for (int outline = 0; outline <= 10; outline++) {
                for (boolean origin : origins) {
                    out.add(textureNameFor(display, font, uploader, origin, res, outline));
                }
            }
        }
    }

    /** 退出世界时调用：清空服务器相关内存状态（缓存文件保留，下次进同服可直接复用）。 */
    public static void resetServerSession() {
        currentServerKey = null;
        clearServerScopedState();
        // 限制模式状态只在本次连接有效，进服时由服务器重新下发（此处清除避免沿用上一服务器状态）
        serverRestrictMode = false;
        // 会话级"一次性机制"标记全部刷新：下次进服重新触发一次
        // （限制模式非库清理 / 未引用字体贴图清理 / 设置界面按需补齐）
        restrictCleanupDoneThisSession = false;
        RESTRICT_CLEANED_LIST_TYPES.clear();
        RESTRICT_LIST_LAST_ARRIVED_MS = 0L;
        RESTRICT_CLEANUP_DUE_MS = 0L;
        pendingUnreferencedTextureCleanup = false;
        unreferencedCleanupDoneThisSession = false;
        domainSettingsEnsureDone = false;
        domainListSyncedThisSession = false;
        try {
            // 限制模式预设目录同步切回常规目录（否则离开限制服后仍看不到自己的常规预设）
            com.example.darksoulsstylepatch.config.ModConfig.setRestrictPresetsActive(false);
        } catch (Exception ignored) {
        }
    }

    /**
     * 清理"当前服务器缓存目录"里的 **非资源库** 文件（限制模式下玩家进入/重新开启时调用一次）。
     * 保留：名字在资源库清单里的文件（无上传者后缀）；带上传者后缀的、以及不在清单里的文件都清掉。
     * **玩家自己的全局文件夹（config/better-biome-display/…）绝不动。**
     * @return 删除的文件数
     */
    public static int cleanNonLibraryCacheFiles() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return 0;
        int deleted = 0;
        // 只保护"**资源库字体**生成的领域名贴图"：它的字体是服务器上的库文件，
        // 删了要重新下发、也不该被当成"玩家上传内容"清掉。
        // 非库字体（玩家上传 / 本地文件）生成的贴图 → **照旧清掉，哪怕它正被某个领域使用**（按你的规则）。
        // **被任何领域引用的资源一律保留**（不分"库/非库" ✔）：
        //   字体贴图 → 只清"没有任何领域引用"的那些 ✔
        //   背景/音效 → 同理，别把玩家正在看的图 / 正在听的音效当场清掉 ✔
        java.util.Set<String> referencedTextures = new java.util.HashSet<>();
        java.util.Set<String> referencedBackgrounds = new java.util.HashSet<>();
        java.util.Set<String> referencedSounds = new java.util.HashSet<>();
        try {
            for (com.example.darksoulsstylepatch.domain.Domain d :
                    com.example.darksoulsstylepatch.domain.client.DomainManager.getAll()) {
                if (d == null) continue;
                if (d.textConfig != null) {
                    String font = d.textConfig.selectedFont;
                    if (font != null && !font.isEmpty() && !"默认".equals(font)) {
                        // 该领域的**所有参数版本**贴图都算"被引用"（只算当前参数那张 →
                        // 参数一改，上一张就被当无引用清掉，还得重新下发/重画 ✗）
                        collectDomainTextureNames(d, referencedTextures);
                    }
                }
                if (d.backgroundConfig != null && d.backgroundConfig.selectedImage != null
                        && !d.backgroundConfig.selectedImage.isEmpty()
                        && !"空".equals(d.backgroundConfig.selectedImage)) {
                    referencedBackgrounds.add(d.backgroundConfig.selectedImage);
                }
                if (d.soundConfig != null && d.soundConfig.selectedSound != null
                        && !d.soundConfig.selectedSound.isEmpty()
                        && !"无".equals(d.soundConfig.selectedSound)) {
                    referencedSounds.add(d.soundConfig.selectedSound);
                }
            }
        } catch (Exception ignored) {
        }
        DomainPayloads.ResourceType[] types = {
                DomainPayloads.ResourceType.FONT,
                DomainPayloads.ResourceType.BACKGROUND,
                DomainPayloads.ResourceType.SOUND,
                DomainPayloads.ResourceType.FONT_TEXTURE
        };
        for (DomainPayloads.ResourceType type : types) {
            File dir = getCacheDir(mc, type);
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (!f.isFile()) continue;
                String fileName = f.getName();
                // 半截的临时文件（上次写入中途退出）一并清掉
                if (fileName.endsWith(".tmp")) {
                    try {
                        java.nio.file.Files.deleteIfExists(f.toPath());
                        deleted++;
                    } catch (IOException ignored) {
                    }
                    continue;
                }
                // 字体贴图：**资源库字体**生成的保留；非库字体生成的（含正在被引用的）都清掉。
                // 缓存目录本身按服务器隔离，所以只在本服目录里判定，不会误动别的服务器。
                if (type == DomainPayloads.ResourceType.FONT_TEXTURE
                        && (referencedTextures.contains(cacheLogicalName(fileName, type))
                            || referencedTextures.contains(cacheBaseName(fileName, type)))) {
                    continue;
                }
                // 背景 / 音效：**正在被领域引用的保留**（其余非库的按限制模式规则清掉 ✔）
                if (type == DomainPayloads.ResourceType.BACKGROUND
                        && referencedBackgrounds.contains(cacheLogicalName(fileName, type))) {
                    continue;
                }
                if (type == DomainPayloads.ResourceType.SOUND
                        && referencedSounds.contains(cacheLogicalName(fileName, type))) {
                    continue;
                }
                // 资源库清单**还没就绪**（进服瞬间清单为空）→ 一律不删：
                // 否则会把"资源库文件"当成非资源库文件误删（实测把库缓存删了 → 重进还要重下/重建）。
                if (getLibraryNames(type.name()).isEmpty()) continue;
                // 资源库文件（有清单名字、且没有上传者后缀）保留；其余一律清掉
                if (!hasCacheOwnerSuffix(fileName, type)
                        && isLibraryName(type.name(), cacheLogicalName(fileName, type))) {
                    continue;
                }
                try {
                    java.nio.file.Files.deleteIfExists(f.toPath());
                    deleted++;
                } catch (IOException ignored) {
                }
            }
        }
        if (deleted > 0) {
            // 只作废"下载记账"，**不再清掉已渲染的贴图/音频内存缓存** ✗：
            //   之前一清，正在显示的领域 HUD 会当场掉回默认字体 ✗（就是"走着走着变默认字体"✔）；
            //   而被保留下来的引用资源本来也不该被作废 ✔。
            requestedResources.clear();
            LIBRARY_DOWNLOAD_REQUESTED.clear();
            PENDING_EXPECTED_HASH.clear();
            CHUNK_DOWNLOAD_BUFFER.clear();
        }
        System.out.println("[BBD] 限制模式：已清理本服非资源库缓存文件 " + deleted + " 个（资源库文件保留）");
        return deleted;
    }

    /** 缓存文件名 → 逻辑名（去掉扩展名与可能的 "__<上传者前8位>" 后缀）。 */
    private static String cacheLogicalName(String fileName, DomainPayloads.ResourceType type) {
        String base = cacheBaseName(fileName, type);
        int sep = base.lastIndexOf("__");
        if (sep > 0 && isOwnerSuffix(base, sep)) return base.substring(0, sep);
        return base;
    }

    /** 缓存文件名是否带"上传者后缀"（= 玩家上传来源的本地文件）。 */
    private static boolean hasCacheOwnerSuffix(String fileName, DomainPayloads.ResourceType type) {
        String base = cacheBaseName(fileName, type);
        int sep = base.lastIndexOf("__");
        return sep > 0 && isOwnerSuffix(base, sep);
    }

    /** 去掉扩展名的缓存文件名。 */
    private static String cacheBaseName(String fileName, DomainPayloads.ResourceType type) {
        if (fileName == null) return "";
        String ext = getExtension(type);
        if (!ext.isEmpty() && fileName.endsWith(ext)) {
            return fileName.substring(0, fileName.length() - ext.length());
        }
        return stripExt(fileName);
    }

    /** base 从 sep 起的后缀是否为 "__" + 8 位十六进制（上传者后缀）。 */
    private static boolean isOwnerSuffix(String base, int sep) {
        if (base.length() - sep - 2 != 8) return false;
        for (int i = sep + 2; i < base.length(); i++) {
            char c = base.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) return false;
        }
        return true;
    }

    /** 清空所有"按服务器隔离"的内存状态（缓存文件与全局 config 目录不受影响）。 */
    private static void clearServerScopedState() {
        LIBRARY_NAMES.clear();
        LIBRARY_HASHES.clear();
        LIBRARY_LAST_REQUEST_MS.clear();
        LIBRARY_DOWNLOAD_REQUESTED.clear();
        requestedResources.clear();
        CHUNK_DOWNLOAD_BUFFER.clear();
        PENDING_EXPECTED_HASH.clear();
        lastTouchDateMap.clear();
        // 换服务器后必须重传（"已上传"指纹不分服务器，否则新服务器上会缺资源）
        try {
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.clearUploadFingerprints();
        } catch (Exception ignored) {
        }
        try {
            com.example.darksoulsstylepatch.domain.client.DomainHudManager.clearResourceCaches();
        } catch (Exception ignored) {
        }
    }

    private static File getCacheDir(MinecraftClient mc, DomainPayloads.ResourceType type) {
        String subDir;
        switch (type) {
            case FONT:
            case FONT_TEXTURE: subDir = "fonts"; break;
            case BACKGROUND: subDir = "backgrounds"; break;
            case SOUND: subDir = "sounds"; break;
            default: subDir = "fonts"; break;
        }
        return new File(mc.runDirectory,
                "config/better-biome-display/cache/" + getServerCacheKey() + "/" + subDir);
    }

    private static String getExtension(DomainPayloads.ResourceType type) {
        switch (type) {
            case FONT: return ".otf";
            case BACKGROUND: return ".png";
            case SOUND: return ".ogg";
            case FONT_TEXTURE: return ".png";
            default: return ".bin";
        }
    }

    // ========== 分块下载拼装缓存（带内存上限，防恶意服务器把客户端内存打爆） ==========
    /** 单块最大字节数（与协议分块一致）。 */
    private static final int CHUNK_BYTES_LIMIT = 65536;
    /** 未完成下载的空闲超时（毫秒）：超过即丢弃。 */
    private static final long PENDING_IDLE_MS = 60_000L;
    /** 未完成下载的键数上限（正常进领域一次最多几个文件）。 */
    private static final int MAX_PENDING_KEYS = 32;
    /** 未完成下载的总字节上限。 */
    private static final long MAX_PENDING_BYTES = 96L * 1024 * 1024;

    /** 一次未完成的下载：边收边长（按实际收到的数据占内存，不再一次预分配）。 */
    private static final class PendingDownload {
        final java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
        long lastTouchedMs;
        PendingDownload(long now) {
            this.lastTouchedMs = now;
        }
    }

    /** 分块拼装缓存：key = type.name() + "/" + name。 */
    private static final java.util.Map<String, PendingDownload> CHUNK_DOWNLOAD_BUFFER = new java.util.HashMap<>();

    /** 丢弃超时未完成的下载缓冲。 */
    private static void sweepIdleDownloads(long now) {
        java.util.Iterator<java.util.Map.Entry<String, PendingDownload>> it = CHUNK_DOWNLOAD_BUFFER.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<String, PendingDownload> e = it.next();
            if (now - e.getValue().lastTouchedMs > PENDING_IDLE_MS) {
                it.remove();
                PENDING_EXPECTED_HASH.remove(e.getKey());
            }
        }
    }

    /** 是否允许为（新）下载开一个缓冲。 */
    private static boolean allowNewDownload(String key) {
        if (CHUNK_DOWNLOAD_BUFFER.containsKey(key)) return true;
        if (CHUNK_DOWNLOAD_BUFFER.size() >= MAX_PENDING_KEYS) return false;
        long bytes = 0L;
        for (PendingDownload p : CHUNK_DOWNLOAD_BUFFER.values()) bytes += p.data.size();
        return bytes < MAX_PENDING_BYTES;
    }

    /** 本次下载的期望内容哈希：key = type.name() + "/" + name（请求时记录，收齐后用于校验）。 */
    private static final java.util.Map<String, String> PENDING_EXPECTED_HASH = new java.util.HashMap<>();

    /** 写入客户端缓存（网络收到资源响应后调用）。 */
    public static void saveClientCache(DomainPayloads.ResourceType type, String name, byte[] content) throws IOException {
        saveClientCache(type, name, content, "");
    }

    /** 写入客户端缓存（owner 非空时文件名带上传者后缀，同名共存时两份文件都在）。 */
    public static void saveClientCache(DomainPayloads.ResourceType type, String name, byte[] content, String owner) throws IOException {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || name == null || name.isEmpty()) return;
        name = sanitizeName(name);
        if (name.isEmpty()) return;
        File dir = getCacheDir(mc, type);
        if (!dir.exists()) Files.createDirectories(dir.toPath());
        File target = new File(dir, name + getExtension(type));
        // 原子写入：先写 .tmp 再 rename，避免下载/写入中途崩溃留下半截文件
        File tmp = new File(dir, name + getExtension(type) + ".tmp");
        Files.write(tmp.toPath(), content);
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** 分块写入客户端缓存（网络收到资源响应块后调用，收齐最后一块写盘）。 */
    public static void saveClientCacheChunk(DomainPayloads.ResourceType type, String name,
                                            int chunkIndex, int totalChunks, byte[] chunk) throws IOException {
        saveClientCacheChunk(type, name, chunkIndex, totalChunks, chunk, "");
    }

    /** 分块写入客户端缓存（owner 参与缓存键与文件名，同名共存时不同上传者的下载互不干扰）。 */
    public static void saveClientCacheChunk(DomainPayloads.ResourceType type, String name,
                                            int chunkIndex, int totalChunks, byte[] chunk, String owner) throws IOException {
        // 安全校验：拒绝非法分块参数（防 OOM）和路径穿越名（防恶意服务器写入任意位置）
        if (totalChunks <= 0 || totalChunks > DomainPayloads.MAX_UPLOAD_CHUNKS) return;
        if (chunkIndex < 0 || chunkIndex >= totalChunks) return;
        // 块长度校验：协议块 ≤64KB（畸形输入直接丢）
        if (chunk == null || chunk.length <= 0 || chunk.length > CHUNK_BYTES_LIMIT) return;
        name = sanitizeName(name);
        if (name.isEmpty()) return;

        long now = System.currentTimeMillis();
        sweepIdleDownloads(now);

        String key = pendingKey(type, name, owner);
        PendingDownload pending = CHUNK_DOWNLOAD_BUFFER.get(key);
        if (chunkIndex == 0) {
            // 第 0 块 = 一次新下载（重试时重置，避免残留旧缓冲把新下载卡死）
            if (!allowNewDownload(key)) return;
            pending = new PendingDownload(now);
            CHUNK_DOWNLOAD_BUFFER.put(key, pending);
        } else if (pending == null || pending.data.size() != chunkIndex * CHUNK_BYTES_LIMIT) {
            // 缺块 / 乱序 / 中间块超长 → 丢弃（不凭空补零）
            return;
        }
        pending.data.write(chunk, 0, chunk.length);
        pending.lastTouchedMs = now;
        if (chunkIndex == totalChunks - 1) {
            CHUNK_DOWNLOAD_BUFFER.remove(key);
            byte[] full = pending.data.toByteArray();
            // 下载哈希校验：内容与请求时期望的哈希不符（服务器换过文件/传输损坏）→ 丢弃，不写盘
            String expected = PENDING_EXPECTED_HASH.remove(key);
            if (expected != null && !expected.isEmpty()) {
                String actual = md5Hex(full);
                if (!expected.equalsIgnoreCase(actual)) {
                    System.err.println("[BBD] 资源下载哈希校验失败：" + key
                            + " 期望=" + expected + " 实际=" + actual);
                    com.example.darksoulsstylepatch.domain.client.DomainHudManager.markResourceDownloadFailed(key);
                    return;
                }
            }
            saveClientCache(type, name, full, owner);
        }
    }

    /** 记录本次下载的期望内容哈希（发送请求时调用，收齐分块后用于校验）。 */
    public static void setPendingExpectedHash(DomainPayloads.ResourceType type, String name, String hash) {
        setPendingExpectedHash(type, name, hash, "");
    }

    /** 记录本次下载的期望内容哈希（带上传者：同名共存时不同上传者的下载互不干扰）。 */
    public static void setPendingExpectedHash(DomainPayloads.ResourceType type, String name, String hash, String owner) {
        if (type == null || name == null || name.isEmpty() || hash == null || hash.isEmpty()) return;
        PENDING_EXPECTED_HASH.put(pendingKey(type, name, owner), hash);
    }

    /** 服务器明确回复"没有该资源（或版本不符）"时清除本次下载的期望哈希记录。 */
    public static void clearPendingDownload(String key) {
        if (key == null) return;
        PENDING_EXPECTED_HASH.remove(key);
        CHUNK_DOWNLOAD_BUFFER.remove(key);
    }

    /** 清洗网络传入的文件逻辑名，防止路径穿越（去 / \ .. 等危险字符）。 */
    public static String sanitizeName(String name) {
        if (name == null) return "";
        String s = name.replace('\\', '_').replace('/', '_');
        s = s.replace("..", "_");
        s = s.replace("\u0000", "_");
        return s;
    }

    // ========== 服务器资源库清单（server_lib；限制模式下下拉"资源库★"分组） ==========
    // 客户端打开领域设置界面时向服务器拉取清单（仅元数据：name/size/hash）；
    // 清单缓存在内存中，界面下拉据此把"资源库文件（★，在上）"与"本地文件（在下）"分组展示。

    /** 各类型的资源库逻辑名（已按 A-Z 排序）。key = type.name()。 */
    private static final java.util.Map<String, List<String>> LIBRARY_NAMES = new java.util.HashMap<>();
    /** 各类型的资源库 逻辑名 → 内容哈希。key = type.name()。 */
    private static final java.util.Map<String, java.util.Map<String, String>> LIBRARY_HASHES = new java.util.HashMap<>();
    /** 各类型清单上次请求时间（毫秒；60 秒内不重复请求，"晚一分钟更新也行"）。 */
    private static final java.util.Map<String, Long> LIBRARY_LAST_REQUEST_MS = new java.util.HashMap<>();
    /** 已显式请求下载的资源库文件（避免重复下载）。key = type.name() + "/" + name。 */
    private static final Set<String> LIBRARY_DOWNLOAD_REQUESTED = new HashSet<>();
    /** 清单更新监听器（设置界面打开时注册，收到清单后刷新下拉）。 */
    private static final List<Runnable> LIBRARY_LISTENERS = new java.util.ArrayList<>();

    /** 清单版本号：每次收到清单 +1（下拉控件据此自动刷新列表，无需注册/注销监听器）。 */
    private static volatile long libraryVersion = 0;

    public static long getLibraryVersion() {
        return libraryVersion;
    }

    /** 服务器是否处于限制模式（由服务器下发；默认 false）。 */
    private static volatile boolean serverRestrictMode = false;

    public static void setServerRestrictMode(boolean on) {
        boolean changed = serverRestrictMode != on;
        serverRestrictMode = on;
        // 限制模式 → 预设目录切换到隔离目录（且禁止导入导出），退出/关闭后切回常规目录
        try {
            com.example.darksoulsstylepatch.config.ModConfig.setRestrictPresetsActive(on);
        } catch (Exception e) {
            System.err.println("[BBD] 切换限制模式预设目录失败：" + e.getMessage());
        }
        if (changed) {
            // 上传通道开关变化 → 作废"已上传"指纹，否则关闭限制模式后领域资源不会重传到服务器
            // （限制模式期间的上传被服务端拒绝，但客户端已把指纹记为"已上传"）
            try {
                com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.clearUploadFingerprints();
            } catch (Exception ignored) {
            }
        }
        // 限制模式：玩家"每次进入该服务器"清一次本服的**非资源库**缓存；
        // 服主关闭后再开（false→true 又算一次变化）→ 会再清一次。
        // 资源库文件保留；玩家自己的全局文件夹（config/better-biome-display/…）不动。
        if (changed && on) {
            try {
                cleanNonLibraryCacheFiles();
            } catch (Exception e) {
                System.err.println("[BBD] 清理非资源库缓存失败：" + e.getMessage());
            }
            // 无论有没有删到文件，都要作废内存里的贴图/音频/字体状态：
            // 否则会继续用"开启限制模式之前"的纹理缓存 → 显示已经不存在的玩家上传字体效果。
            try {
                com.example.darksoulsstylepatch.domain.client.DomainHudManager.clearResourceCaches();
            } catch (Exception ignored) {
            }
            try {
                com.example.darksoulsstylepatch.client.HudRenderer.clearMediaCaches();
                com.example.darksoulsstylepatch.client.HudRenderer.invalidateFontState();
            } catch (Exception ignored) {
            }
        }
        if (changed) {
            // 模式变化 → 让所有下拉列表立刻重建：
            // 自由模式只列玩家自己的文件（不列资源库），限制模式才列资源库（★ 在上）
            libraryVersion++;
        }
        System.out.println("[BBD] 收到限制模式状态：" + (on ? "开启" : "关闭"));
    }

    public static boolean isServerRestrictMode() {
        return serverRestrictMode;
    }

    /** 注册清单更新监听器。 */
    public static void addLibraryListener(Runnable listener) {
        if (listener != null && !LIBRARY_LISTENERS.contains(listener)) LIBRARY_LISTENERS.add(listener);
    }

    /** 取消监听器（界面关闭时调用，避免泄漏）。 */
    public static void removeLibraryListener(Runnable listener) {
        LIBRARY_LISTENERS.remove(listener);
    }

    /**
     * 请求某类型的资源库清单（进领域等自动场景调用）。
     * 已成功收到过清单 → 60 秒内不重复请求（"晚一分钟更新也行"）；
     * **从未收到过清单则忽略去重、必须请求**（否则切换服务器清空清单后会被去重挡住，界面列表一直空）。
     */
    public static void requestLibraryList(String typeName) {
        requestLibraryList(typeName, false);
    }

    /**
     * 强制重新拉取清单（**打开设置界面时调用**，忽略 60 秒去重）。
     * 这样管理员替换了服务器资源库里的同名文件后，重新打开界面即可看到最新列表与内容。
     */
    public static void refreshLibraryList(String typeName) {
        requestLibraryList(typeName, true);
    }

    private static void requestLibraryList(String typeName, boolean force) {
        if (typeName == null) return;
        Long last = LIBRARY_LAST_REQUEST_MS.get(typeName);
        long now = System.currentTimeMillis();
        boolean alreadyReceived = LIBRARY_HASHES.containsKey(typeName);
        if (!force && alreadyReceived && last != null && now - last < 60000L) return;
        LIBRARY_LAST_REQUEST_MS.put(typeName, now);
        DomainPayloads.ResourceType type = resourceTypeOf(typeName);
        if (type == null) return;
        com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.requestLibraryList(type);
    }

    /** 收到服务器清单（网络回调）。解析 name/size/hash 并缓存，然后通知监听器刷新 UI。 */
    public static void onLibraryListReceived(DomainPayloads.ResourceType type, String json) {
        List<String> names = new java.util.ArrayList<>();
        java.util.Map<String, String> hashes = new java.util.HashMap<>();
        try {
            com.google.gson.JsonArray arr = new com.google.gson.Gson().fromJson(json, com.google.gson.JsonArray.class);
            if (arr != null) {
                for (com.google.gson.JsonElement el : arr) {
                    if (!el.isJsonObject()) continue;
                    com.google.gson.JsonObject obj = el.getAsJsonObject();
                    if (!obj.has("name")) continue;
                    String name = obj.get("name").getAsString();
                    if (name == null || name.isEmpty()) continue;
                    names.add(name);
                    if (obj.has("hash")) hashes.put(name, obj.get("hash").getAsString());
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 资源库清单解析失败：" + e.getMessage());
        }
        names.sort(String::compareToIgnoreCase);
        LIBRARY_NAMES.put(type.name(), names);
        LIBRARY_HASHES.put(type.name(), hashes);
        com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 收到资源库清单：type=" + type + " count=" + names.size());
        // 清单到达后：限制模式下"本服本次连接还没清过缓存" → 现在补做一次
        // （进服瞬间清单为空时不敢删，怕把资源库文件当非库删掉；现在能正确区分了）
        try {
            // [D] 限制模式：等**图片清单 + 音效清单都到齐**、再稳定 2 秒，才清理非库缓存 ✔
            //（清单乱序/分次到达时提前清会清错或漏清；自由模式**不做**这类清理 ✔）
            if (isServerRestrictMode()) {
                RESTRICT_CLEANED_LIST_TYPES.add(type.name());
                RESTRICT_LIST_LAST_ARRIVED_MS = System.currentTimeMillis();
                if (RESTRICT_CLEANED_LIST_TYPES.contains("BACKGROUND")
                        && RESTRICT_CLEANED_LIST_TYPES.contains("SOUND")) {
                    RESTRICT_CLEANUP_DUE_MS = RESTRICT_LIST_LAST_ARRIVED_MS;
                }
                // 清单到达 → 解除"限制模式首次进服的领域资源屏蔽"
                domainResourceBlockedForRestrictFirstJoin = false;
            }
        } catch (Exception ignored) {
        }
        // 清单变化 → 让"内容与清单哈希不符"的本地旧缓存失效（管理员替换了同名库文件时）
        invalidateChangedLibraryCache(type);
        // 版本号 +1：设置界面的下拉控件在下一次渲染时自动重建选项（不依赖展开/重新打开界面）
        libraryVersion++;
        for (Runnable l : new java.util.ArrayList<>(LIBRARY_LISTENERS)) {
            try {
                l.run();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 清单更新后使"内容哈希与清单不符"的本地缓存失效（服务器替换了同名库文件时）。
     * 只处理**本服务器缓存目录**内、且逻辑名出现在清单里（清单带哈希）的文件；
     * 玩家自己的存档目录/全局 config 文件一概不动。
     * 清理后：下拉预览、HUD 显示、进领域都会自动重新下载最新内容。
     * @return 被清理的文件数量
     */
    private static int invalidateChangedLibraryCache(DomainPayloads.ResourceType type) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || type == null) return 0;
        java.util.Map<String, String> hashes = LIBRARY_HASHES.get(type.name());
        if (hashes == null || hashes.isEmpty()) return 0;
        File dir = getCacheDir(mc, type);
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int removed = 0;
        for (File f : files) {
            if (!f.isFile()) continue;
            String name = stripExt(f.getName());
            String expect = hashes.get(name);
            if (expect == null || expect.isEmpty()) continue;
            if (expect.equalsIgnoreCase(md5OfFile(f))) continue;
            try {
                java.nio.file.Files.deleteIfExists(f.toPath());
                String key = type.name() + "/" + name;
                LIBRARY_DOWNLOAD_REQUESTED.remove(key);
                requestedResources.remove(key);
                lastTouchDateMap.remove(key);
                PENDING_EXPECTED_HASH.remove(key);
                removed++;
                System.out.println("[BBD] 资源库文件已更新，清理本地旧缓存：" + key);
            } catch (IOException e) {
                System.err.println("[BBD] 清理失效缓存失败：" + f.getName() + " -> " + e.getMessage());
            }
        }
        if (removed > 0) {
            // 文件内容换了 → 纹理/音频等内存缓存必须失效，否则仍显示旧内容
            try {
                com.example.darksoulsstylepatch.domain.client.DomainHudManager.clearResourceCaches();
            } catch (Exception ignored) {
            }
            try {
                com.example.darksoulsstylepatch.client.HudRenderer.clearMediaCaches();
            } catch (Exception ignored) {
            }
        }
        return removed;
    }

    /** 某类型的资源库逻辑名列表（未拉取到则为空列表，绝不会为 null）。 */
    public static List<String> getLibraryNames(String typeName) {
        List<String> list = LIBRARY_NAMES.get(typeName);
        return list != null ? list : java.util.Collections.emptyList();
    }

    /** 某类型某逻辑名是否为资源库文件。 */
    public static boolean isLibraryName(String typeName, String name) {
        if (typeName == null || name == null) return false;
        List<String> list = LIBRARY_NAMES.get(typeName);
        return list != null && list.contains(name);
    }

    /**
     * 判定某引用是否来自资源库：
     * - 配置里显式记录了来源（true=资源库 / false=本地）时，按记录值；
     * - 旧数据未记录（null）时，按"名字是否在资源库清单中"推断（保持旧行为，不破坏旧领域）。
     */
    public static boolean resolveLibraryOrigin(Boolean explicit, DomainPayloads.ResourceType type, String name) {
        if (explicit != null) return explicit;
        return type != null && isLibraryName(type.name(), name);
    }

    /**
     * 保存领域后调用：若该领域引用了"不在服务器资源库的本地文件"，且服务器处于限制模式，
     * 给**保存这个领域的玩家本人**发一条提示（消息栏，仅本人可见）——其他玩家看不到这些本地文件。
     * 自由模式下本地文件会随领域上传同步，故不提示。
     * @return 是否发出了提示
     */
    public static boolean warnLocalRefsOnDomainSaved(Domain d) {
        if (d == null || !serverRestrictMode) return false;
        java.util.List<String> names = new java.util.ArrayList<>();
        if (d.textConfig != null && d.textConfig.selectedFont != null
                && !d.textConfig.selectedFont.isEmpty() && !"默认".equals(d.textConfig.selectedFont)
                && !resolveLibraryOrigin(d.textConfig.selectedFontFromLibrary,
                        DomainPayloads.ResourceType.FONT, d.textConfig.selectedFont)) {
            names.add(d.textConfig.selectedFont);
        }
        if (d.backgroundConfig != null && d.backgroundConfig.selectedImage != null
                && !d.backgroundConfig.selectedImage.isEmpty() && !"空".equals(d.backgroundConfig.selectedImage)
                && !resolveLibraryOrigin(d.backgroundConfig.selectedImageFromLibrary,
                        DomainPayloads.ResourceType.BACKGROUND, d.backgroundConfig.selectedImage)) {
            names.add(d.backgroundConfig.selectedImage);
        }
        if (d.soundConfig != null && d.soundConfig.selectedSound != null
                && !d.soundConfig.selectedSound.isEmpty() && !"无".equals(d.soundConfig.selectedSound)
                && !resolveLibraryOrigin(d.soundConfig.selectedSoundFromLibrary,
                        DomainPayloads.ResourceType.SOUND, d.soundConfig.selectedSound)) {
            names.add(d.soundConfig.selectedSound);
        }
        if (names.isEmpty()) return false;
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc != null && mc.player != null) {
                // false → 进聊天框（与"玩家输入指令后显示的那块"同一位置），不走正下方消息栏
                mc.player.sendMessage(net.minecraft.text.Text.translatable(
                        "better-biome-display.domain.saved_local_refs", String.join("、", names)), false);
            }
        } catch (Exception ignored) {
        }
        return true;
    }

    /**
     * 进领域时刷新"该领域引用了资源库来源的那些类型"的清单（强制，忽略 60 秒去重）。
     * 目的：服主替换了 server_lib 里的同名文件后，客户端能拿到新哈希 → 旧缓存失效 → 自动重新下载并显示新文件。
     */
    public static void refreshLibraryListsForDomain(Domain d) {
        if (d == null) return;
        try {
            if (d.textConfig != null && resolveLibraryOrigin(d.textConfig.selectedFontFromLibrary,
                    DomainPayloads.ResourceType.FONT, d.textConfig.selectedFont)) {
                refreshLibraryList(DomainPayloads.ResourceType.FONT.name());
            }
            if (d.backgroundConfig != null && resolveLibraryOrigin(d.backgroundConfig.selectedImageFromLibrary,
                    DomainPayloads.ResourceType.BACKGROUND, d.backgroundConfig.selectedImage)) {
                refreshLibraryList(DomainPayloads.ResourceType.BACKGROUND.name());
            }
            if (d.soundConfig != null && resolveLibraryOrigin(d.soundConfig.selectedSoundFromLibrary,
                    DomainPayloads.ResourceType.SOUND, d.soundConfig.selectedSound)) {
                refreshLibraryList(DomainPayloads.ResourceType.SOUND.name());
            }
        } catch (Exception e) {
            System.err.println("[BBD] 刷新资源库清单失败：" + e.getMessage());
        }
    }

    /** 资源库某逻辑名的内容哈希（未知返回 ""）。 */
    public static String getLibraryHash(String typeName, String name) {
        java.util.Map<String, String> map = LIBRARY_HASHES.get(typeName);
        if (map == null || name == null) return "";
        String h = map.get(name);
        return h != null ? h : "";
    }

    /**
     * 确保某"资源库文件"已下载到本地缓存（用户在界面点选资源库文件时调用）。
     * 已缓存且内容哈希与资源库清单一致 → 跳过；否则向服务器请求（服务端优先查上传存储、再查 server_lib），
     * 并带上期望哈希，服务端/客户端双向校验内容，避免服务器换过同名文件后仍显示旧内容。
     */
    public static void ensureLibraryResource(DomainPayloads.ResourceType type, String name) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || name == null || name.isEmpty()) return;
        String safe = sanitizeName(name);
        if (safe.isEmpty()) return;
        String expected = getLibraryHash(type.name(), name);
        String key = type.name() + "/" + name;
        File cacheFile = new File(getCacheDir(mc, type), safe + getExtension(type));
        if (cacheFile.exists()) {
            // 清单没给哈希（旧服务器/未拉取到）或本地内容一致 → 直接复用缓存
            if (expected.isEmpty() || expected.equalsIgnoreCase(md5OfFile(cacheFile))) return;
            // 资源库文件已更新（同名不同内容）→ 删除旧缓存后重新下载
            System.out.println("[BBD] 资源库文件内容已变化，重新下载：" + key);
            try {
                java.nio.file.Files.deleteIfExists(cacheFile.toPath());
            } catch (IOException ignored) {
            }
            LIBRARY_DOWNLOAD_REQUESTED.remove(key);
            requestedResources.remove(key);
        }
        if (!LIBRARY_DOWNLOAD_REQUESTED.add(key)) return;
        System.out.println("[BBD] 下载资源库文件：" + key);
        com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendResourceRequest(type, name, expected, true);
    }

    // ========== 引用带内容哈希（规格：保存领域时记录引用文件的内容哈希） ==========
    // 领域引用资源时记录 md5，进领域按内容校验：本地缓存内容与引用不符 → 重新下载；
    // 服务端下发时也按该哈希校验（服务器同名文件被替换 → 回 found=false，客户端回退显示）。

    /**
     * 某引用（类型 + 逻辑名）的期望内容哈希：
     * 资源库文件以服务器清单哈希为准；本地文件用文件内容 md5；未知返回 ""。
     */
    public static String resolveReferenceHash(DomainPayloads.ResourceType type, String name) {
        return resolveReferenceHash(type, name, resolveLibraryOrigin(null, type, name));
    }

    /** 按"来源"解析引用内容哈希：资源库来源以清单哈希为准，本地来源以玩家自己文件的 md5 为准。 */
    public static String resolveReferenceHash(DomainPayloads.ResourceType type, String name, boolean fromLibrary) {
        if (name == null || name.isEmpty()) return "";
        if ("默认".equals(name) || "空".equals(name) || "无".equals(name)) return "";
        if (fromLibrary) {
            String libHash = getLibraryHash(type.name(), name);
            if (!libHash.isEmpty()) return libHash;
        }
        File f = findClientResource(type, name, fromLibrary);
        return f != null ? md5OfFile(f) : "";
    }

    /**
     * 为领域引用的字体/背景/音效填充内容哈希（保存领域时调用，随领域一起持久化）。
     * 哈希进入领域数据后，进领域即可按内容校验本地缓存与服务器下发内容。
     */
    public static void fillReferenceHashes(Domain d) {
        if (d == null) return;
        try {
            if (d.textConfig != null) {
                d.textConfig.fontContentHash = resolveReferenceHash(
                        DomainPayloads.ResourceType.FONT, d.textConfig.selectedFont,
                        resolveLibraryOrigin(d.textConfig.selectedFontFromLibrary,
                                DomainPayloads.ResourceType.FONT, d.textConfig.selectedFont));
            }
            if (d.backgroundConfig != null) {
                d.backgroundConfig.imageContentHash = resolveReferenceHash(
                        DomainPayloads.ResourceType.BACKGROUND, d.backgroundConfig.selectedImage,
                        resolveLibraryOrigin(d.backgroundConfig.selectedImageFromLibrary,
                                DomainPayloads.ResourceType.BACKGROUND, d.backgroundConfig.selectedImage));
            }
            if (d.soundConfig != null) {
                d.soundConfig.soundContentHash = resolveReferenceHash(
                        DomainPayloads.ResourceType.SOUND, d.soundConfig.selectedSound,
                        resolveLibraryOrigin(d.soundConfig.selectedSoundFromLibrary,
                                DomainPayloads.ResourceType.SOUND, d.soundConfig.selectedSound));
            }
        } catch (Exception e) {
            System.err.println("[BBD] 填充引用内容哈希失败：" + e.getMessage());
        }
    }

    /**
     * 删除"当前服务器缓存目录"内的某个资源文件（命中并删除返回 true）。
     * 只删缓存目录内的文件，绝不删存档目录/全局 config 里的玩家文件。
     */
    private static boolean deleteCacheFile(DomainPayloads.ResourceType type, String name, String owner) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return false;
        String safe = sanitizeName(name);
        if (safe.isEmpty()) return false;
        String suffix = ownerSuffix(owner);
        File cacheFile = suffix.isEmpty()
                ? new File(getCacheDir(mc, type), safe + getExtension(type))
                : new File(getCacheDir(mc, type), safe + suffix + getExtension(type));
        if (suffix.isEmpty()) {
            // 老缓存命名兜底
            if (!cacheFile.exists()) cacheFile = new File(getCacheDir(mc, type), safe + getExtension(type));
        } else if (!cacheFile.exists()) {
            return false;
        }
        if (!cacheFile.exists()) return false;
        try {
            return java.nio.file.Files.deleteIfExists(cacheFile.toPath());
        } catch (IOException e) {
            return false;
        }
    }

    /** 文件名（type.name() 形式）→ ResourceType。 */
    private static DomainPayloads.ResourceType resourceTypeOf(String typeName) {
        try {
            return DomainPayloads.ResourceType.valueOf(typeName);
        } catch (Exception e) {
            return null;
        }
    }

    // ========== 多人按需请求 ==========

    /** 已请求过服务器的资源（避免重复请求）。key = type.name() + "/" + name。 */
    private static final Set<String> requestedResources = new HashSet<>();

    /**
     * 检查领域引用的资源本地是否有；缺失且未请求过则向服务器发请求包。
     * 单机（IntegratedServer）不处理——单机资源已随存档复制。
     */
    /** 上次执行 ensureResources 的时间（节流用）。 */
    private static long lastEnsureAllMs = 0L;

    public static void ensureResources(Domain domain) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return;
        if (domain == null) return;

        // 节流：资源未就绪时渲染循环会**每帧**调这里；若内部有目录扫描/哈希计算，
        // 每帧跑一次就是掉帧。500ms 一次足够（下载完成会由网络回调触发刷新）。
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastEnsureAllMs < 500L) return;
        lastEnsureAllMs = nowMs;
        long t0 = System.nanoTime();
        // 领域数据到手后，补做"进服时因数据未同步而挂起的未引用贴图清理"
        if (pendingUnreferencedTextureCleanup) {
            try {
                cleanUnreferencedFontTextureCache();
            } catch (Exception ignored) {
            }
        }
        // 进服屏蔽期：领域方面的资源（**字体贴图 / 背景 / 音效**）一律不读取、不请求、不下载
        if (isDomainResourceBlocked()) return;

        // 多人玩家用"领域名+字体"贴图显示领域名（字体库 TTF 不再下发，规格四）：
        // 领域用了自定义字体 → 需要服务端生成的 FONT_TEXTURE 贴图下载到本地
        // （贴图由服务端按内容参数生成，无预先记录哈希，故不按内容校验）
        if (domain.textConfig != null && domain.textConfig.selectedFont != null
                && !"默认".equals(domain.textConfig.selectedFont)
                && !domain.textConfig.selectedFont.isEmpty()) {
            ensureOne(DomainPayloads.ResourceType.FONT_TEXTURE, domainTextureName(domain), "", false);
        }
        ensureOne(DomainPayloads.ResourceType.BACKGROUND,
                domain.backgroundConfig != null ? domain.backgroundConfig.selectedImage : null,
                domain.backgroundConfig != null ? domain.backgroundConfig.imageContentHash : null,
                domain.backgroundConfig != null && resolveLibraryOrigin(domain.backgroundConfig.selectedImageFromLibrary,
                        DomainPayloads.ResourceType.BACKGROUND, domain.backgroundConfig.selectedImage),
                domain.backgroundConfig != null && domain.backgroundConfig.imageUploader != null
                        ? domain.backgroundConfig.imageUploader : "");
        ensureOne(DomainPayloads.ResourceType.SOUND,
                domain.soundConfig != null ? domain.soundConfig.selectedSound : null,
                domain.soundConfig != null ? domain.soundConfig.soundContentHash : null,
                domain.soundConfig != null && resolveLibraryOrigin(domain.soundConfig.selectedSoundFromLibrary,
                        DomainPayloads.ResourceType.SOUND, domain.soundConfig.selectedSound),
                domain.soundConfig != null && domain.soundConfig.soundUploader != null
                        ? domain.soundConfig.soundUploader : "");
        com.example.darksoulsstylepatch.util.BbdLog.timeIfSlow("进领域资源校验", t0, 5);
    }

    /**
     * 确保某资源本地可用（缺失才请求服务器）。
     * expectedHash 非空时按内容校验：本地缓存内容与引用不符 → 删除缓存并重新下载；
     * 非缓存来源（存档/全局 config 的玩家文件）无法替换，直接回退显示。
     */
    private static void ensureOne(DomainPayloads.ResourceType type, String name, String expectedHash) {
        ensureOne(type, name, expectedHash, false);
    }

    private static void ensureOne(DomainPayloads.ResourceType type, String name, String expectedHash, boolean fromLibrary) {
        ensureOne(type, name, expectedHash, fromLibrary, "");
    }

    /**
     * 确保某资源本地可用（缺失才请求服务器）。
     * owner 非空 → 按 (名字+上传者) 精确请求/缓存（同名共存，A 与 B 的同名文件互不覆盖）。
     */
    /** 字体贴图"服务端暂时没有"的重试状态：name → [下次可请求时间(ms), 已重试次数]。 */
    private static final java.util.Map<String, long[]> FONT_TEXTURE_RETRY = new java.util.HashMap<>();
    private static final int FONT_TEXTURE_MAX_RETRIES = 8;
    private static final long FONT_TEXTURE_RETRY_INTERVAL_MS = 1000L;

    /**
     * 字体贴图"服务端暂时没有"（很可能还在**排队生成**：每 tick 一张、有间隔）→
     * **不当永久失败**：清掉"已请求"标记，隔 {@link #FONT_TEXTURE_RETRY_INTERVAL_MS} 再请求，最多重试
     * {@link #FONT_TEXTURE_MAX_RETRIES} 次。生成好之后下一次请求就能拿到，避免"刚保存完进领域一直看不到"。
     */
    public static void allowFontTextureRetry(String texName) {
        if (texName == null || texName.isEmpty()) return;
        long[] st = FONT_TEXTURE_RETRY.get(texName);
        if (st == null) st = new long[]{0L, 0L};
        if (st[1] >= FONT_TEXTURE_MAX_RETRIES) return;
        st[0] = System.currentTimeMillis() + FONT_TEXTURE_RETRY_INTERVAL_MS;
        st[1] = st[1] + 1;
        FONT_TEXTURE_RETRY.put(texName, st);
        // 允许 ensureResources 再发一次（计时未到之前由上面 ensureOne 的检查挡住，避免每帧重发）
        // 注意：ensureOne 存的是 pendingKey = "TYPE/名字/上传者"（上传者为空时结尾还有个 /），
        // 所以必须按前缀删除整个键，否则删不掉 → 重试形同虚设（领域 HUD 会一直不显示）。
        String prefix = DomainPayloads.ResourceType.FONT_TEXTURE.name() + "/" + texName + "/";
        requestedResources.removeIf(k -> k.startsWith(prefix));
        System.out.println("[BBD] 字体贴图服务端暂缺，稍后重试（第 " + st[1] + " 次）：" + texName);
    }

    /** 字体贴图下载成功 → 清掉重试状态。 */
    public static void clearFontTextureRetry(String texName) {
        if (texName != null) FONT_TEXTURE_RETRY.remove(texName);
    }

    private static void ensureOne(DomainPayloads.ResourceType type, String name, String expectedHash,
                                 boolean fromLibrary, String owner) {
        if (name == null || name.isEmpty()) return;
        // 过滤默认值
        if (type == DomainPayloads.ResourceType.FONT && "默认".equals(name)) return;
        if (type == DomainPayloads.ResourceType.BACKGROUND && "空".equals(name)) return;
        if (type == DomainPayloads.ResourceType.SOUND && ("无".equals(name) || name.isEmpty())) return;

        // 字体贴图：还在"等重试"的间隔内 → 不要重复请求（否则会每帧重发）
        if (type == DomainPayloads.ResourceType.FONT_TEXTURE) {
            long[] retry = FONT_TEXTURE_RETRY.get(name);
            if (retry != null && retry[1] > 0 && System.currentTimeMillis() < retry[0]) return;
        }

        // 资源库来源：以"当前清单哈希"为准（领域里记录的哈希可能在服主替换同名库文件后过期）；
        // 清单暂未拉到则退回记录值，清单到达后会再触发一次校验/下载。
        String expected = expectedHash;
        if (fromLibrary) {
            String libHash = getLibraryHash(type.name(), name);
            if (!libHash.isEmpty()) expected = libHash;
        }

        File local = findClientResource(type, name, fromLibrary, owner);
        if (local != null) {
            // 未记录期望哈希 → 沿用原行为（本地已有即可用）
            if (expected == null || expected.isEmpty()) return;
            // 内容一致 → 可用；不一致 → 若是本服务器缓存则删除重下，否则（本地文件）回退显示
            if (expected.equalsIgnoreCase(md5OfFile(local))) return;
            if (!deleteCacheFile(type, name, owner)) return;
            System.out.println("[BBD] 本地缓存与引用内容不符，重新下载：" + type.name() + "/" + name);
        }

        String key = pendingKey(type, name, owner);
        if (requestedResources.contains(key)) return;
        requestedResources.add(key);
        com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 请求资源下载：" + key + (fromLibrary ? "（来源=资源库）" : "（来源=本地）"));

        try {
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendResourceRequest(type, name,
                    expected == null ? "" : expected, fromLibrary, owner);
        } catch (Exception e) {
            System.err.println("[BBD] 请求领域资源失败：" + e.getMessage());
        }
    }

    /** 下载/待校验状态的键（含上传者：同名共存时不同上传者的同名文件互不干扰）。 */
    public static String pendingKey(DomainPayloads.ResourceType type, String name, String owner) {
        return type.name() + "/" + name + "/" + (owner == null ? "" : owner);
    }

    /** 客户端本地是否有该资源（先查缓存，再查存档目录，再查全局 config）。 */
    public static File findClientResource(DomainPayloads.ResourceType type, String name) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || name == null || name.isEmpty()) return null;
        String safe = sanitizeName(name);
        if (safe.isEmpty()) return null;
        // 旧顺序（无来源信息时的兼容路径）：缓存 → 存档目录 → 全局 config
        File cacheFile = findInCache(mc, type, safe, "");
        if (cacheFile != null) return cacheFile;
        File saveFile = findInSaveDir(mc, type, safe);
        if (saveFile != null) return saveFile;
        return findInGlobalConfig(mc, type, safe);
    }

    /**
     * 按"来源"解析资源文件（同名资源库文件与本地文件按下拉所选分组区分）：
     * - fromLibrary=true（资源库来源）：先查缓存（服务端下发的资源库文件），再查存档目录，最后兜底全局 config；
     * - fromLibrary=false（本地来源）：先查全局 config（玩家自己选择的文件），再查缓存（他人上传/下载），再查存档目录。
     */
    public static File findClientResource(DomainPayloads.ResourceType type, String name, boolean fromLibrary) {
        return findClientResource(type, name, fromLibrary, "");
    }

    /** 同上，并带"上传者"（同名共存：本地缓存按"名字__上传者前8位"定位，A/B 的同名文件互不覆盖）。 */
    public static File findClientResource(DomainPayloads.ResourceType type, String name, boolean fromLibrary, String owner) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || name == null || name.isEmpty()) return null;
        String safe = sanitizeName(name);
        if (safe.isEmpty()) return null;

        if (fromLibrary) {
            // 资源库来源：统一走"缓存（服务端下发的副本）→ 存档目录（单机/房主）"。
            // **不回退到玩家自己的全局 config** —— 否则玩家若有同名本地文件会顶替掉资源库文件，
            // 服主替换库文件后也永远看不到新效果。
            File cacheFile = findInCache(mc, type, safe, "");
            if (cacheFile != null) return cacheFile;
            return findInSaveDir(mc, type, safe);
        }

        // 本地来源：玩家自己的文件优先
        File globalFile = findInGlobalConfig(mc, type, safe);
        if (globalFile != null) return globalFile;
        File cacheFile = findInCache(mc, type, safe, owner);
        if (cacheFile != null) return cacheFile;
        return findInSaveDir(mc, type, safe);
    }

    /** 只查"玩家自己的全局文件夹"（上传判断用：避免把别人的缓存文件当成自己的上传）。 */
    public static File findLocalOwnFile(DomainPayloads.ResourceType type, String name) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || name == null || name.isEmpty()) return null;
        String safe = sanitizeName(name);
        if (safe.isEmpty()) return null;
        return findInGlobalConfig(mc, type, safe);
    }

    /** 本地缓存（多人下载）中的资源文件；owner 非空时优先取"带上传者后缀"的那份。 */
    private static File findInCache(MinecraftClient mc, DomainPayloads.ResourceType type, String name, String owner) {
        File dir = getCacheDir(mc, type);
        String suffix = ownerSuffix(owner);
        if (!suffix.isEmpty()) {
            File own = new File(dir, name + suffix + getExtension(type));
            if (own.exists()) {
                touchCache(type, name, own);
                return own;
            }
        }
        File cacheFile = new File(dir, name + getExtension(type));
        if (cacheFile.exists()) {
            touchCache(type, name, cacheFile);
            return cacheFile;
        }
        return null;
    }

    /** 上传者后缀（取 UUID 前 8 位；空=无后缀，兼容旧缓存文件名）。 */
    private static String ownerSuffix(String owner) {
        if (owner == null || owner.isEmpty()) return "";
        String s = owner.replace("-", "");
        if (s.length() > 8) s = s.substring(0, 8);
        if (s.isEmpty()) return "";
        return "__" + s;
    }

    /** 单机/局域网 host：资源随存档复制在存档目录（含"名字__哈希.ext"格式）。 */
    private static File findInSaveDir(MinecraftClient mc, DomainPayloads.ResourceType type, String name) {
        if (mc.getServer() == null || !mc.isInSingleplayer()) return null;
        try {
            File saveDir = mc.getServer().getSavePath(net.minecraft.util.WorldSavePath.ROOT).toFile();
            // FONT_TEXTURE 贴图存在存档 fonts/ 目录（与字体同目录，规格四）
            String saveSubDir = type == DomainPayloads.ResourceType.FONT_TEXTURE
                    ? "fonts" : type.name().toLowerCase();
            File domainDir = new File(new File(saveDir, "better-biome-display"), saveSubDir);
            if (domainDir.exists()) {
                File[] dfiles = domainDir.listFiles();
                if (dfiles != null) {
                    File fallback = null;
                    for (File f : dfiles) {
                        if (!f.isFile()) continue;
                        // 精确匹配逻辑名（不再按 "名字__" 前缀匹配：名字本身可能含 "__"）；
                        // 大小写不敏感（Windows 下 A.ttf 与 a.ttf 是同一文件）
                        if (logicalNameOfStored(f.getName()).equalsIgnoreCase(name)) {
                            if (hasValidExtension(type, f.getName())) return f;
                            if (fallback == null) fallback = f; // 扩展名不合法时兜底（保持旧行为）
                        }
                    }
                    if (fallback != null) return fallback;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 存储文件名 → 逻辑名：只把结尾真正的"__&lt;32位md5&gt;"去掉。
     * 不能无脑按最后一个 "__" 切：玩家自己起的名字里就可能含 "__"（例：4.危！_绿幕与黑幕__Av1）。
     */
    private static String logicalNameOfStored(String fileName) {
        if (fileName == null) return "";
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        int sep = base.lastIndexOf("__");
        if (sep > 0 && sep + 2 + 32 == base.length() && isHex32(base, sep + 2)) {
            return base.substring(0, sep);
        }
        return base;
    }

    /** base 从 from 起是否恰好是 32 位十六进制（md5）。 */
    private static boolean isHex32(String base, int from) {
        for (int i = from; i < from + 32; i++) {
            char c = base.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    /**
     * 该类型的合法扩展名：同目录下 A.otf / A.ttf 并存时优先取合法扩展名那个，
     * 避免"取目录里第一个"导致的随机结果。
     */
    private static boolean hasValidExtension(DomainPayloads.ResourceType type, String fileName) {
        String lower = fileName == null ? "" : fileName.toLowerCase(java.util.Locale.ROOT);
        switch (type) {
            case FONT: return lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc");
            case BACKGROUND: return lower.endsWith(".png");
            case SOUND: return lower.endsWith(".ogg");
            default: return true;
        }
    }

    /** 全局 config（玩家自己的资源）中的资源文件。 */
    private static File findInGlobalConfig(MinecraftClient mc, DomainPayloads.ResourceType type, String name) {
        String subDir;
        switch (type) {
            case FONT: subDir = "fonts"; break;
            case BACKGROUND: subDir = "backgrounds"; break;
            case SOUND: subDir = "sounds"; break;
            default: return null;
        }
        File globalDir = new File(mc.runDirectory, "config/better-biome-display/" + subDir);
        File[] files = globalDir.listFiles();
        if (files != null) {
            File fallback = null;
            for (File f : files) {
                if (!f.isFile()) continue;
                // 本地目录里文件名去掉扩展名就是逻辑名（不做"__哈希"切分，名字本身可含 "__"）；
                // 大小写不敏感，避免名字大小写不符时找不到文件
                if (stripExt(f.getName()).equalsIgnoreCase(name)) {
                    if (hasValidExtension(type, f.getName())) return f;
                    if (fallback == null) fallback = f;
                }
            }
            return fallback;
        }
        return null;
    }

    /** 在服务器资源库目录中按逻辑名查找字体文件（server_lib 直接放文件，名字去扩展名即逻辑名）。 */
    private static File findLibFont(File libDir, String fontName) {
        if (libDir == null || !libDir.exists() || fontName == null || fontName.isEmpty()) return null;
        File[] files = libDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) continue;
                if (stripExt(f.getName()).equals(fontName)) return f;
            }
        }
        return null;
    }

    /** 在服务端已上传字体目录中按逻辑名查找字体文件（兼容"名字__哈希.ext"与"名字.ext"，多个取最新）。 */
    private static File findUploadedFont(File uploadedFontsDir, String fontName) {
        if (uploadedFontsDir == null || !uploadedFontsDir.exists()) return null;
        if (fontName == null || fontName.isEmpty()) return null;
        fontName = sanitizeName(fontName);
        if (fontName.isEmpty()) return null;
        File[] files = uploadedFontsDir.listFiles();
        File best = null;
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) continue;
                if (f.getName().startsWith(fontName + "__") || stripExt(f.getName()).equals(fontName)) {
                    if (best == null || f.lastModified() > best.lastModified()) best = f;
                }
            }
        }
        return best;
    }

    // ========== 客户端缓存 TTL 清理（无引用自动删除） ==========
    // 客户端缓存按服务器隔离（config/better-biome-display/cache/<服务器标识>/...），
    // 且跨存档/跨会话复用，不能用"当前服务器领域列表"判定无引用（会误删其他服务器还在用的文件）。
    // 改用 TTL：文件被领域命中使用（findClientResource 命中缓存）时刷新最后访问时间，
    // 启动游戏时扫描：超过配置天数（默认 30，范围 3-60）未访问的文件自动删除；
    // 下次需要时 ensureResources 会重新下载。

    /**
     * touch 节流：以自然日（每天 0 点）为基准，同一天内同一文件只刷新一次时间戳。
     * 跨天后再次进入引用该资源的领域才会刷新。默认清理时间（30 天）很长，
     * 无需游戏内反复写盘；每天第一次进入时刷新一次即可保证文件不被自动清理。
     */
    private static final String DATE_KEY_FORMAT = "yyyy-MM-dd";
    /** 记录每个缓存文件最近一次 touch 的日期。key = type.name() + "/" + name。
     * 用 ConcurrentHashMap：touchCache 可能被网络收包线程与渲染线程并发调用。 */
    private static final java.util.Map<String, String> lastTouchDateMap = new java.util.concurrent.ConcurrentHashMap<>();

    /** 缓存命中时刷新最后访问时间（每天 0 点后最多刷新一次）。 */
    private static void touchCache(DomainPayloads.ResourceType type, String name, File cacheFile) {
        String key = type.name() + "/" + name;
        String today = new java.text.SimpleDateFormat(DATE_KEY_FORMAT).format(new java.util.Date());
        String lastDate = lastTouchDateMap.get(key);
        // 同一天已刷新过则跳过（0 点后日期变化会自然触发再次刷新）
        if (today.equals(lastDate)) return;
        lastTouchDateMap.put(key, today);
        try {
            cacheFile.setLastModified(System.currentTimeMillis());
        } catch (Exception ignored) {
        }
    }

    /** 读取配置的缓存保留天数（兜底默认 30，范围 3-60）。 */
    public static long getCacheTtlDays() {
        try {
            int days = com.example.darksoulsstylepatch.config.ModConfig.cacheTtlDays;
            if (days < 3) days = 30;
            if (days > 60) days = 60;
            return days;
        } catch (Exception e) {
            return 30L;
        }
    }

    /**
     * 清理过期缓存（启动游戏时调用一次）：
     * 删除超过配置天数未访问的客户端缓存文件，
     * 并清除对应的已请求记录（下次需要时允许重新下载）。
     */
    public static void cleanupExpiredCache() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return;
        long ttlDays = getCacheTtlDays();
        long cutoff = System.currentTimeMillis() - ttlDays * 24 * 60 * 60 * 1000L;
        File cacheRoot = new File(mc.runDirectory, "config/better-biome-display/cache");
        File[] entries = cacheRoot.listFiles();
        if (entries == null) return;
        int totalDeleted = 0;
        for (File entry : entries) {
            if (!entry.isDirectory()) continue;
            // [④] 单机 / 局域网房主那一份（cache/local）**不做 30 天 TTL 清理** ✗：
            //   它是房主自己的资源缓存（背景/音效等），按需求全部永久保留 ✔；
            //   多人服务器各自的缓存（cache/server_xxx）仍按配置天数清理 ✔（那才是玩家端缓存）。
            if (SERVER_KEY_LOCAL.equals(entry.getName())) continue;
            // 旧版扁平结构：cache/{fonts,backgrounds,sounds}/文件（历史遗留，一并按 TTL 清理）
            String flatType = typeNameOfDir(entry.getName());
            if (flatType != null) {
                totalDeleted += cleanupDirFiles(entry, flatType, cutoff);
                continue;
            }
            // 新版按服务器隔离结构：cache/<服务器标识>/{fonts,backgrounds,sounds}/文件
            File[] typeDirs = entry.listFiles();
            if (typeDirs == null) continue;
            for (File typeDir : typeDirs) {
                if (!typeDir.isDirectory()) continue;
                String typeName = typeNameOfDir(typeDir.getName());
                if (typeName == null) continue;
                totalDeleted += cleanupDirFiles(typeDir, typeName, cutoff);
            }
        }
        // 只有清理了文件才打印（避免每次启动刷屏）
        if (totalDeleted > 0) {
            System.out.println("[BBD] 缓存清理 ttlDays=" + ttlDays + " 删除=" + totalDeleted + " 个文件");
        }
    }

    /** 目录名 → 资源类型名（fonts→FONT、backgrounds→BACKGROUND、sounds→SOUND；非资源目录返回 null）。 */
    private static String typeNameOfDir(String dirName) {
        switch (dirName) {
            case "fonts": return "FONT";
            case "backgrounds": return "BACKGROUND";
            case "sounds": return "SOUND";
            default: return null;
        }
    }

    /** 清理某类型目录中超过 cutoff（毫秒时间戳）未访问的文件，返回删除数量。 */
       private static int cleanupDirFiles(File dir, String typeName, long cutoff) {
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int deleted = 0;
        for (File f : files) {
            if (!f.isFile()) continue;
            if (f.lastModified() >= cutoff) continue;
            String name = stripExt(f.getName());
            try {
                java.nio.file.Files.deleteIfExists(f.toPath());
                requestedResources.remove(typeName + "/" + name);
                lastTouchDateMap.remove(typeName + "/" + name);
                deleted++;
            } catch (IOException e) {
                System.err.println("[BBD] 清理过期缓存失败：" + f.getName() + " -> " + e.getMessage());
            }
        }
        return deleted;
    }
}
