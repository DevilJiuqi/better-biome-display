package com.example.darksoulsstylepatch.domain.util;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.network.DomainPayloads;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 服务端「领域名 + 字体」贴图生成服务（**纯 CPU，零客户端依赖**）。
 *
 * <p>为什么单独拆出来：这套逻辑原来长在 {@code domain.client.DomainResourceManager} 里，
 * 但服务端每 tick / 每 5 分钟都要调用它（补画缺失贴图、回收无引用贴图）。
 * 专用服务器加载不到客户端类，所以把纯 CPU 的那一半搬到这里。</p>
 *
 * <p>本类**只做**：算贴图名（md5）、排队、光栅化成 PNG、清理无引用文件。
 * 不做：客户端缓存、资源下载、资源库清单、界面提示。</p>
 *
 * <p>⚠️ 与客户端的一致性：贴图文件名（{@link #textureNameFor}）必须与客户端
 * {@code DomainResourceManager.domainTextureName} 算出的 md5 **完全相同**，
 * 否则服务端画的图客户端永远请求不到。两边的公式都固定为：
 * md5(领域名|字体|上传者|来源L或U|清晰度|描边|布局版本3)</p>
 */
public final class ServerFontTextureService {

    private ServerFontTextureService() {
    }

    /** 贴图命名布局版本：布局规则一改就要 +1，旧图会因名字变化被自然淘汰。 */
    private static final String TEXTURE_LAYOUT_VERSION = "3";

    /** 两张贴图之间至少间隔的 tick 数（≈0.5 秒）：防止集中光栅化累积 native 堆破坏。 */
    private static final int TEX_MIN_INTERVAL_TICKS = 10;

    /** 无引用贴图的保留时长（10 分钟）：超过才回收，避免"刚画好就被删"。 */
    private static final long FONT_TEXTURE_TTL_MS = 10 * 60 * 1000L;

    private static long texLastGenTick = -10000L;

    // ==================== 基础工具（纯 Java） ====================

    /** 领域 HUD 实际显示的领域名（空名兜底）。 */
    public static String domainDisplayName(Domain d) {
        if (d == null || d.name == null || d.name.isEmpty()) return "(未命名)";
        return d.name;
    }

    /**
     * 按参数算贴图名（md5，不含扩展名）。
     * 与客户端的公式**必须完全一致**。
     */
    public static String textureNameFor(String display, String font, String uploader, boolean fromLibrary,
                                        int resolution, int outline) {
        String origin = fromLibrary ? "L" : "U";
        return md5Hex(display + "|" + font + "|" + (uploader == null ? "" : uploader) + "|" + origin + "|"
                + resolution + "|" + outline + "|" + TEXTURE_LAYOUT_VERSION);
    }

    /**
     * 按领域算贴图名。{@code fromLibrary} 由调用方判定：
     * 服务端通常用「该字体是否存在于 server_lib」来判定（与 {@link #enqueueForDomain} 内部一致）。
     */
    public static String domainTextureName(Domain d, boolean fromLibrary) {
        if (d == null || d.textConfig == null) {
            return textureNameFor(domainDisplayName(d), "默认", "", false, 4, 0);
        }
        String font = d.textConfig.selectedFont != null ? d.textConfig.selectedFont : "默认";
        String uploader = d.textConfig.fontUploader != null ? d.textConfig.fontUploader : "";
        return textureNameFor(domainDisplayName(d), font, uploader, fromLibrary,
                d.textConfig.fontResolution, d.textConfig.outlineWidth);
    }

    /** 逻辑名清洗（防路径穿越）：只保留字母数字与 . _ - 空格，其余换成下划线。 */
    public static String sanitizeName(String name) {
        if (name == null) return "";
        String s = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (s.isEmpty()) return "";
        return s;
    }

    /** 去掉文件扩展名。 */
    public static String stripExt(String name) {
        if (name == null) return "";
        int idx = name.lastIndexOf('.');
        return idx > 0 ? name.substring(0, idx) : name;
    }

    /** 字符串 md5（小写十六进制；失败时退回 hashCode，保证不抛异常）。 */
    public static String md5Hex(String input) {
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

    /** 字节内容 md5（小写；失败返回 ""）。 */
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

    /** 文件内容 md5（小写；不存在/读取失败返回 ""）。 */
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

    /** 在 server_lib 字体目录中按逻辑名查找（去扩展名即逻辑名）。 */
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

    /**
     * 在指定目录中按逻辑名查找字体文件（去扩展名匹配）。
     *
     * <p>用途：单人 / 局域网房主场景下，服务端和客户端是同一个进程，
     * 房主放在 {@code config/better-biome-display/fonts/} 里的字体要能被服务端找到。
     * 原来这里调的是客户端方法 {@code findClientResource}，专用服务器会
     * {@code NoClassDefFoundError}，所以改成直接查目录（等价行为，且双端安全）。</p>
     */
    public static File findFontInDir(File dir, String fontName) {
        if (dir == null || !dir.isDirectory() || fontName == null || fontName.isEmpty()) return null;
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (!f.isFile()) continue;
            if (stripExt(f.getName()).equals(fontName)) return f;
        }
        return null;
    }

    /** 在"玩家已上传字体"目录中按逻辑名查找（兼容 "名字__哈希.ext" 与 "名字.ext"，多个取最新）。 */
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

    // ==================== 生成队列 ====================

    /** 一张待生成的贴图任务。 */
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

    /** 预览贴图"正在画"：玩家 → 正在画的贴图名（同一玩家同一时刻只有一张在画）。 */
    private static final Map<java.util.UUID, String> PREVIEW_INFLIGHT = new java.util.HashMap<>();

    /** 预览贴图"谁要的"：贴图名 → 发起请求的玩家（画好后**只发给他**）。 */
    private static final Map<String, java.util.UUID> PREVIEW_REQUESTER = new java.util.HashMap<>();

    /** 已"按需发出去"的预览贴图（避免重复发送）。 */
    private static final Set<String> PREVIEW_PUSHED = new HashSet<>();

    /** "最新一次请求"的完整参数（等当前这张画完后复检用）。 */
    private static final class PreviewReq {
        final String texName;
        final PendingTex tex;

        PreviewReq(String texName, PendingTex tex) {
            this.texName = texName;
            this.tex = tex;
        }
    }

    private static final Map<java.util.UUID, PreviewReq> PREVIEW_LATEST = new java.util.HashMap<>();

    /**
     * 排队生成一张贴图。
     * 已有同名文件（= 参数没变）→ 直接忽略，不重复绘制。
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
     * 为一个领域安排贴图生成（找字体文件 → 入队；找不到/字体非法 → 记日志并跳过）。
     *
     * @return true = 已存在或已入队；false = 没安排（字体缺失/非法）
     */
    public static boolean enqueueForDomain(File fontsDir, File uploadedFontsDir, File serverLibFontsDir,
                                           Map<String, File> uploadedFontFiles, Domain d) {
        if (d == null || d.textConfig == null || fontsDir == null) return false;
        String fontName = d.textConfig.selectedFont;
        if (fontName == null || fontName.isEmpty() || "默认".equals(fontName)) return false;

        // 来源判定（与 domainTextureName 必须用同一个结论）
        // 旧数据未记录来源（null）→ 沿用旧行为：server_lib 有同名文件即视为资源库来源
        Boolean explicitOrigin = d.textConfig.selectedFontFromLibrary;
        boolean fromLibrary = explicitOrigin != null
                ? explicitOrigin
                : (serverLibFontsDir != null && findLibFont(serverLibFontsDir, fontName) != null);

        String texName = domainTextureName(d, fromLibrary);
        if (new File(fontsDir, texName + ".png").exists()) return true; // 幂等

        String uploader = d.textConfig.fontUploader == null ? "" : d.textConfig.fontUploader;
        File fontFile = null;
        if (fromLibrary) {
            if (serverLibFontsDir != null) fontFile = findLibFont(serverLibFontsDir, fontName);
        } else {
            // 本地来源：优先"该引用上传者名下"的字体文件（同名共存：A/B 各自的"仿宋"各生成各的贴图）
            if (uploadedFontFiles != null && !uploader.isEmpty()) {
                fontFile = uploadedFontFiles.get(fontName + "|" + uploader);
            }
            if (fontFile == null && uploader.isEmpty() && uploadedFontsDir != null) {
                fontFile = findUploadedFont(uploadedFontsDir, fontName);
            }
            // 房主本机兜底（与 DomainNetwork 里"按需请求"那条路同一份逻辑）：
            // 单机 / 局域网房主时客户端与服务端同进程，字体就在本机 config/better-biome-display/fonts 下，
            // 不需要走上传。专用服务器上这个目录通常没有该文件 → 仍然记"跳过"，行为不变。
            if (fontFile == null) {
                fontFile = findFontInDir(new java.io.File(
                        net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().toFile(),
                        "config/better-biome-display/fonts"), fontName);
            }
        }

        if (fontFile == null) {
            File[] uploadedList = uploadedFontsDir == null ? null : uploadedFontsDir.listFiles();
            System.err.println("[BBD] 贴图生成跳过（找不到字体文件）：领域=\"" + domainDisplayName(d) + "\" 字体=\""
                    + fontName + "\" 来源=" + (fromLibrary ? "资源库" : "本地")
                    + " 上传者=" + (uploader.isEmpty() ? "无" : uploader)
                    + " 库目录=" + (serverLibFontsDir == null ? "null" : serverLibFontsDir.getAbsolutePath())
                    + "(存在=" + (serverLibFontsDir != null && serverLibFontsDir.isDirectory()) + ")"
                    + " 上传字体文件数=" + (uploadedList == null ? -1 : uploadedList.length));
            return false;
        }

        // 结构预校验：畸形字体在原生光栅化（stb）时可能越界崩进程，服务端也会中招
        if (!com.example.darksoulsstylepatch.config.ResourceValidator.isFontUsable(fontFile)) {
            System.err.println("[BBD] 领域字体结构非法，跳过贴图生成（回退默认字体）：" + fontFile.getName());
            return false;
        }

        // 不立即光栅化 → 入队，由服务端 tick 驱动（每 tick 最多 1 张、间隔 ≥0.5s）
        enqueueFontTexture(texName, fontsDir, fontFile, domainDisplayName(d),
                d.textConfig.fontResolution, d.textConfig.outlineWidth);
        com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 贴图已入队：领域=\"" + domainDisplayName(d) + "\" 字体=" + fontName
                + " res=" + d.textConfig.fontResolution + " outline=" + d.textConfig.outlineWidth
                + " 来源=" + (fromLibrary ? "资源库" : "本地") + " 当前队列=" + pendingFontTextureCount());
        return true;
    }

    // ==================== 预览贴图（按需现画） ====================

    /** 供服务端 tick 用：当前"有请求者、还没发出去"的预览贴图（贴图名 → 请求者）。 */
    public static Map<String, java.util.UUID> previewRequesters() {
        synchronized (PENDING_FONT_TEXTURES) {
            Map<String, java.util.UUID> out = new java.util.HashMap<>(PREVIEW_REQUESTER);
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

    /**
     * 安排一张"预览用"贴图（防高频）：
     * 1) 该玩家**正在画** → 不受理新请求，只记下最新参数；
     * 2) 当前这张画完后 → 比对最新参数，不一致就再画一次最新那张。
     */
    public static void enqueuePreviewFontTexture(String texName, File fontsDir, File fontFile, String display,
                                                 int resolution, int outline, java.util.UUID requester) {
        if (texName == null || texName.isEmpty() || fontsDir == null || fontFile == null) return;
        PendingTex task = new PendingTex(fontsDir, fontFile, display, resolution, outline);
        boolean enqueued = false;
        synchronized (PENDING_FONT_TEXTURES) {
            if (requester != null) {
                if (PREVIEW_INFLIGHT.containsKey(requester)) {
                    PREVIEW_LATEST.put(requester, new PreviewReq(texName, task));
                    return;
                }
                PREVIEW_INFLIGHT.put(requester, texName);
                PREVIEW_LATEST.remove(requester);
                PREVIEW_REQUESTER.put(texName, requester);
            }
            if (new File(fontsDir, texName + ".png").exists() || PENDING_FONT_TEXTURES.containsKey(texName)) {
                if (requester != null) PREVIEW_INFLIGHT.remove(requester);
                return;
            }
            PENDING_FONT_TEXTURES.put(texName, task);
            enqueued = true;
        }
        if (enqueued) {
            com.example.darksoulsstylepatch.util.BbdLog.debug("[BBD] 预览贴图已入队：领域=\"" + display + "\" res=" + resolution + " outline=" + outline
                    + " 当前队列=" + pendingFontTextureCount());
        }
    }

    /** 待生成的贴图数量（调试/日志用）。 */
    public static int pendingFontTextureCount() {
        synchronized (PENDING_FONT_TEXTURES) {
            return PENDING_FONT_TEXTURES.size();
        }
    }

    /**
     * 服务端按需补画：按"贴图名(md5)"反查领域 → 现安排生成。
     *
     * @return true = 已存在或已安排；false = 没匹配到领域
     */
    public static boolean enqueueMissingFontTexture(File fontsDir, File uploadedFontsDir, File serverLibFontsDir,
                                                    Map<String, File> uploadedFontFiles,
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
            // 两种来源都试一遍（与 collectFontTextureNames 的"双来源"口径一致）
            for (boolean fromLib : new boolean[]{false, true}) {
                if (!texName.equals(domainTextureName(d, fromLib))) continue;
                if (enqueueForDomain(fontsDir, uploadedFontsDir, serverLibFontsDir, uploadedFontFiles, d)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ==================== 每 tick 生成一张 ====================

    /**
     * 服务端每 tick 调用：**每 tick 最多生成 1 张**，且与上一张至少间隔
     * {@link #TEX_MIN_INTERVAL_TICKS} tick。没有待生成任务时几乎零开销。
     */
    public static void tickPendingFontTextures() {
        final String key;
        final PendingTex task;
        synchronized (PENDING_FONT_TEXTURES) {
            if (PENDING_FONT_TEXTURES.isEmpty()) return;
            long nowTick = System.currentTimeMillis() / 50L; // 近似 tick 计数（节流用）
            if (nowTick - texLastGenTick < TEX_MIN_INTERVAL_TICKS) return;
            java.util.Iterator<Map.Entry<String, PendingTex>> it = PENDING_FONT_TEXTURES.entrySet().iterator();
            Map.Entry<String, PendingTex> e = it.next();
            key = e.getKey();
            task = e.getValue();
            it.remove();
            texLastGenTick = nowTick;
        }
        try {
            File target = new File(task.fontsDir, key + ".png");
            if (target.exists()) return; // 排队期间已经生成过 → 不重复画
            long t0Nanos = System.nanoTime();
            byte[] png = renderDomainNamePng(task);
            long costMs = (System.nanoTime() - t0Nanos) / 1_000_000L;
            if (png == null) {
                System.err.println("[BBD] 生成领域名贴图失败（空结果）：name=" + task.display
                        + " res=" + task.resolution + " outline=" + task.outline + " 耗时=" + costMs + "ms");
                return;
            }
            Files.write(target.toPath(), png);
            // 该玩家这一张画完了 → 释放；若期间改过参数 → 再画一次最新那张
            synchronized (PENDING_FONT_TEXTURES) {
                java.util.UUID owner = null;
                java.util.Iterator<Map.Entry<java.util.UUID, String>> itInflight =
                        PREVIEW_INFLIGHT.entrySet().iterator();
                while (itInflight.hasNext()) {
                    Map.Entry<java.util.UUID, String> en = itInflight.next();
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
                        PREVIEW_REQUESTER.put(latest.texName, owner);
                        PENDING_FONT_TEXTURES.putIfAbsent(latest.texName, latest.tex);
                        System.out.println("[BBD] 预览参数已变化 → 紧接着再画最新一张：" + latest.texName);
                    }
                }
            }
            System.out.println("[BBD] 生成领域名贴图：name=" + task.display + " res=" + task.resolution
                    + " outline=" + task.outline + " key=" + key + " 耗时=" + costMs + "ms");
        } catch (Exception e) {
            System.err.println("[BBD] 生成领域名贴图失败：" + e.getMessage());
        }
    }

    /**
     * 画一张领域名贴图。
     * <p>专用服务器上本进程**没有** LWJGL（原版服务器不带），必须走 {@link ServerLwjglBootstrap}
     * 里那个"自带 LWJGL 的隔离类加载器"；客户端 / 单机 / 局域网房主则用 Minecraft 自带的那份，
     * 直接调用 {@link DomainNameTexture}（行为与之前完全一致）。</p>
     * <p>注意：直接调用被单独放进 {@link #renderWithLocalLwjgl}，专用服务器永远不会执行到那个方法，
     * 因此不会提前链接到本进程不存在的 LWJGL 类。</p>
     */
    private static byte[] renderDomainNamePng(PendingTex task) {
        if (ServerLwjglBootstrap.isDedicatedServer()) {
            return ServerLwjglBootstrap.renderPng(task.display, task.fontFile, task.resolution, task.outline);
        }
        return renderWithLocalLwjgl(task);
    }

    /** 客户端 / 集成服务端路径：用本进程已有的 LWJGL 直接画。 */
    private static byte[] renderWithLocalLwjgl(PendingTex task) {
        return DomainNameTexture.renderToPng(task.display, task.fontFile, task.resolution, task.outline);
    }

    // ==================== 全量同步 + 清理 ====================

    /** 只补画，不清理。 */
    public static void syncFontTextures(File fontsDir, File uploadedFontsDir, File serverLibFontsDir,
                                        List<Domain> domains, Set<String> referencedNames) {
        syncFontTextures(fontsDir, uploadedFontsDir, serverLibFontsDir, domains, referencedNames, null);
    }

    /** 补画 + 清理（清理见下个重载的说明，服务端通常传 cleanup=false）。 */
    public static void syncFontTextures(File fontsDir, File uploadedFontsDir, File serverLibFontsDir,
                                        List<Domain> domains, Set<String> referencedNames,
                                        Map<String, File> uploadedFontFiles) {
        syncFontTextures(fontsDir, uploadedFontsDir, serverLibFontsDir, domains, referencedNames,
                uploadedFontFiles, true);
    }

    /**
     * @param cleanup true=顺便清理无引用文件；false=只补画。
     *                <p>服务端调用时要传 false：贴图目录是**所有维度共用**的，
     *                按"当前维度"清理会把别的维度的贴图误删。</p>
     */
    public static void syncFontTextures(File fontsDir, File uploadedFontsDir, File serverLibFontsDir,
                                        List<Domain> domains, Set<String> referencedNames,
                                        Map<String, File> uploadedFontFiles, boolean cleanup) {
        if (fontsDir == null) return;
        try {
            Files.createDirectories(fontsDir.toPath());
        } catch (IOException e) {
            System.err.println("[BBD] 创建字体贴图目录失败：" + e.getMessage());
            return;
        }

        if (domains != null) {
            for (Domain d : domains) {
                enqueueForDomain(fontsDir, uploadedFontsDir, serverLibFontsDir, uploadedFontFiles, d);
            }
        }

        if (!cleanup || referencedNames == null) return;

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
                    // 无引用 + 超过 TTL 才删：给下载/按需请求留窗口，不会"刚画好就被删"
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

    /**
     * 收集所有领域引用的贴图名（不含扩展名）。
     *
     * <p>⚠️ 每个领域同时加入 **L（资源库）与 U（本地）两种来源** 的贴图名。
     * 原因：旧领域没记来源标记时，客户端按资源库清单推断、服务端按 server_lib 推断，
     * 两端可能得出不同的来源位 → 名字不同 → 正在用的那张会被误判"无引用"并在 10 分钟后删掉。
     * 两种都算被引用，顶多多留一张，**绝不误删**。</p>
     */
    public static Set<String> collectFontTextureNames(List<Domain> domains) {
        Set<String> names = new HashSet<>();
        if (domains == null) return names;
        for (Domain d : domains) {
            if (d == null || d.textConfig == null) continue;
            if (d.textConfig.selectedFont == null || d.textConfig.selectedFont.isEmpty()
                    || "默认".equals(d.textConfig.selectedFont)) continue;
            String display = domainDisplayName(d);
            String font = d.textConfig.selectedFont;
            String uploader = d.textConfig.fontUploader == null ? "" : d.textConfig.fontUploader;
            try {
                names.add(textureNameFor(display, font, uploader, true,
                        d.textConfig.fontResolution, d.textConfig.outlineWidth));
                names.add(textureNameFor(display, font, uploader, false,
                        d.textConfig.fontResolution, d.textConfig.outlineWidth));
            } catch (Exception ignored) {
            }
        }
        return names;
    }

    /** 当前是否还有待生成的贴图（供调试）。 */
    public static boolean hasPending() {
        synchronized (PENDING_FONT_TEXTURES) {
            return !PENDING_FONT_TEXTURES.isEmpty();
        }
    }
}
