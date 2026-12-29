package com.example.darksoulsstylepatch.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 自定义资源的"结构预校验"：在把文件交给原生解析器之前先检查一遍。
 *
 * 为什么需要：字体走 stb_truetype、音效走 stb_vorbis，都是原生库。畸形输入可能**越界读写导致进程级崩溃**，
 * 这种崩溃 Java 层的 try/catch 兜不住（不是异常，是进程直接死）。所以只能"提前拦"：
 * 结构明显不合法 → 直接不用它 → 走既有回退路径（默认字体 / 不出音效），等价于"发现问题就退回默认状态"。
 *
 * 设计原则（重要）：**只拒绝明确非法的，拿不准一律放行**。宁可漏掉个别畸形文件，
 * 也绝不能把正常文件误判为非法（否则用户会遇到"明明选了字体/音效却失效"）。
 * 已用真实样本实测：369 个系统字体（含 36MB 的 CJK 字库）无误杀；5 个真实 ogg 无误杀；
 * 微软放在系统字体目录里的畸形陷阱样本 mstmc.ttf 被正确拒绝。
 *
 * 写文件校验只读**头部 64KB 窗口**（表目录 + 常见表数据都在其中），不整文件读入，因此大字体也能校验。
 *
 * 能挡住：改名文件（拿 mp3 当 ogg 等）、手搓/拼凑的畸形文件、表越界的字体、loca 装不下字形的字体。
 * 挡不住：专门针对 stb 某个越界 bug 构造的精准攻击样本（那种只能靠升级 stb 或独立进程沙箱）。
 */
public final class ResourceValidator {

    private ResourceValidator() {}

    /** 字体校验读取的头部窗口大小（表目录 + head/maxp 等常见表数据都在其中）。 */
    private static final int FONT_HEADER_WINDOW = 64 * 1024;
    /** 字体文件大小"荒谬"上限：超过则不做校验（保守放行），避免对大文件做无意义读取。 */
    public static final long MAX_FONT_BYTES = 256L * 1024 * 1024;
    /** 音效文件大小上限：解码是整文件读入内存，超限直接不播。 */
    public static final long MAX_SOUND_BYTES = 64L * 1024 * 1024;
    /**
     * **本地**自定义文件的单文件上限**默认值**（20MB，玩家可自行调整）：
     * 超出即"无法识别"——字体回退默认字体、音效不播。
     * 依据：常见中文字库（如仿宋 ≈10MB）留了一倍余量；超大文件读入内存/光栅化代价过高。
     */
    public static final long DEFAULT_MAX_LOCAL_FILE_BYTES = 20L * 1024 * 1024;

    /** 玩家可调的本地单文件上限（字节），来源见 config/better-biome-display/client-limits.json。 */
    private static volatile long maxLocalFileBytes = DEFAULT_MAX_LOCAL_FILE_BYTES;

    /** 本地背景图片默认上限：文件大小 10MB、总像素数 4096×4096（玩家可在 client-limits.json 分别调整）。 */
    public static final long DEFAULT_MAX_LOCAL_IMAGE_BYTES = 10L * 1024 * 1024;
    public static final long DEFAULT_MAX_LOCAL_IMAGE_PIXELS = 4096L * 4096L;
    private static volatile long maxLocalImageBytes = DEFAULT_MAX_LOCAL_IMAGE_BYTES;
    private static volatile long maxLocalImagePixels = DEFAULT_MAX_LOCAL_IMAGE_PIXELS;

    /** client-limits.json 上次读取的修改时间（玩家改完文件自动重载，无需重启游戏）。 */
    private static volatile long limitsLastModified = Long.MIN_VALUE;
    private static volatile boolean limitsChecked = false;
    /** 配置文件修改时间的最短检查间隔（避免渲染每帧都去 stat 文件）。 */
    private static volatile long lastLimitsCheckMs = 0L;
    /** 配置重载版本号（每次 client-limits.json 变化 +1），供渲染缓存清理失败标记。 */
    private static volatile long limitsVersion = 0L;

    /** 当前生效的本地单文件上限（字节）：字体/音效使用。 */
    public static long getMaxLocalFileBytes() {
        ensureLocalLimitsLoaded();
        return maxLocalFileBytes;
    }

    /** 程序内直接设置本地单文件上限（bytes ≤ 0 表示回到默认值）。 */
    public static void setMaxLocalFileBytes(long bytes) {
        maxLocalFileBytes = bytes > 0 ? bytes : DEFAULT_MAX_LOCAL_FILE_BYTES;
    }

    /** 当前生效的本地背景图片文件大小上限（字节）。 */
    public static long getMaxLocalImageBytes() {
        ensureLocalLimitsLoaded();
        return maxLocalImageBytes;
    }

    /** 当前生效的本地背景图片总像素数上限。 */
    public static long getMaxLocalImagePixels() {
        ensureLocalLimitsLoaded();
        return maxLocalImagePixels;
    }

    /** 当前配置版本号（client-limits.json 每次重新加载后递增）。 */
    public static long getLimitsVersion() {
        ensureLocalLimitsLoaded();
        return limitsVersion;
    }

    /** 程序内直接设置本地图片大小上限（bytes ≤ 0 表示回到默认值）。 */
    public static void setMaxLocalImageBytes(long bytes) {
        maxLocalImageBytes = bytes > 0 ? bytes : DEFAULT_MAX_LOCAL_IMAGE_BYTES;
        limitsVersion++;
    }

    /** 程序内直接设置本地图片总像素数上限（pixels ≤ 0 表示回到默认值）。 */
    public static void setMaxLocalImagePixels(long pixels) {
        maxLocalImagePixels = pixels > 0 ? pixels : DEFAULT_MAX_LOCAL_IMAGE_PIXELS;
        limitsVersion++;
    }

    /** 客户端配置目录（<游戏目录>/config/better-biome-display，由各端初始化时注入）。 */
    private static volatile File configDirOverride = null;

    /** 由客户端初始化代码注入配置目录（本类要保持纯 Java，不能直接依赖加载器 API）。 */
    public static void setConfigDir(File dir) {
        if (dir != null) configDirOverride = dir;
    }

    /** client-limits.json 路径。 */
    private static File clientLimitsFile() {
        File dir = configDirOverride;
        if (dir == null) {
            // 兜底：未注入时按 JVM 工作目录（多数启动器下即游戏目录）；
            // 读不到就退回默认值，不影响正常使用。
            dir = new File(System.getProperty("user.dir", "."), "config/better-biome-display");
        }
        return new File(dir, "client-limits.json");
    }

    /**
     * 读取玩家配置的本地单文件上限：
     * - 文件不存在 → 写出默认配置（玩家据此知道有这项、可自行调整）；
     * - 文件被编辑过（修改时间变化）→ 自动重新加载，无需重启游戏；
     * - 读失败/值非法 → 回到默认值（绝不影响正常使用）。
     */
    private static void ensureLocalLimitsLoaded() {
        try {
            long now = System.currentTimeMillis();
            if (limitsChecked && now - lastLimitsCheckMs < 1000L) return;
            lastLimitsCheckMs = now;
            File f = clientLimitsFile();
            long lm = f.exists() ? f.lastModified() : -1L;
            if (limitsChecked && lm == limitsLastModified) return;
            limitsChecked = true;
            limitsLastModified = lm;

            long fileMb = DEFAULT_MAX_LOCAL_FILE_BYTES / 1024L / 1024L;
            long imageMb = DEFAULT_MAX_LOCAL_IMAGE_BYTES / 1024L / 1024L;
            long imagePixels = DEFAULT_MAX_LOCAL_IMAGE_PIXELS;
            boolean writeFile = false;
            boolean rewrite = false;

            if (f.exists()) {
                String txt = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                if (hasField(txt, "maxLocalFileMb")) {
                    fileMb = parseLongField(txt, "maxLocalFileMb", fileMb);
                }
                if (hasField(txt, "maxLocalImageMb")) {
                    imageMb = parseLongField(txt, "maxLocalImageMb", imageMb);
                } else {
                    rewrite = true;
                }
                if (hasField(txt, "maxLocalImagePixels")) {
                    imagePixels = parseLongField(txt, "maxLocalImagePixels", imagePixels);
                } else {
                    rewrite = true;
                }
            } else {
                writeFile = true;
            }

            if (writeFile || rewrite) {
                File parent = f.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                Files.write(f.toPath(), buildDefaultLimitsJson(fileMb, imageMb, imagePixels)
                        .getBytes(StandardCharsets.UTF_8));
                limitsLastModified = f.lastModified();
            }

            maxLocalFileBytes = fileMb <= 0 ? DEFAULT_MAX_LOCAL_FILE_BYTES : fileMb * 1024L * 1024L;
            maxLocalImageBytes = imageMb <= 0 ? DEFAULT_MAX_LOCAL_IMAGE_BYTES : imageMb * 1024L * 1024L;
            maxLocalImagePixels = imagePixels <= 0 ? DEFAULT_MAX_LOCAL_IMAGE_PIXELS : imagePixels;
            limitsVersion++;
        } catch (Exception e) {
            maxLocalFileBytes = DEFAULT_MAX_LOCAL_FILE_BYTES;
            maxLocalImageBytes = DEFAULT_MAX_LOCAL_IMAGE_BYTES;
            maxLocalImagePixels = DEFAULT_MAX_LOCAL_IMAGE_PIXELS;
        }
    }

    /** 配置文本里是否存在指定字段（只认 "key": 形式，不误匹配说明文字）。 */
    private static boolean hasField(String txt, String key) {
        return java.util.regex.Pattern.compile("\"" + java.util.regex.Pattern.quote(key) + "\"\\s*:")
                .matcher(txt).find();
    }

    /** 读取 JSON 文本里的整数字段，不存在/非法返回默认值。 */
    private static long parseLongField(String txt, String key, long def) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"" + java.util.regex.Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+)").matcher(txt);
        if (!m.find()) return def;
        try {
            return Long.parseLong(m.group(1));
        } catch (Exception e) {
            return def;
        }
    }

    private static String buildDefaultLimitsJson(long fileMb, long imageMb, long imagePixels) {
        return "{\n"
                + "  \"maxLocalFileMb\": " + fileMb + ",\n"
                + "  \"maxLocalImageMb\": " + imageMb + ",\n"
                + "  \"maxLocalImagePixels\": " + imagePixels + ",\n"
                + "  \"_说明\": \"本地自定义文件上限。maxLocalFileMb：本地字体/音效单文件上限，单位 MB（默认 20）；"
                + "maxLocalImageMb：本地背景图片文件大小上限，单位 MB（默认 10）；"
                + "maxLocalImagePixels：本地背景图片总像素数上限（默认 16777216，即 4096×4096）。"
                + "填 0 或负数 = 使用默认值。改完保存即刻生效，无需重启游戏。"
                + "领域模式下上传到服务器仍以服务器配额与限制为准。\"\n"
                + "}\n";
    }

    // ================== 字体（ttf / otf / ttc） ==================

    /** 字体文件是否可用（结构校验）。读文件失败、超大文件、无法判定时返回 true（保守放行）。 */
    public static boolean isFontUsable(File f) {
        if (f == null || !f.isFile()) return false;
        long len = f.length();
        if (len < 12L) return false;
        if (len > MAX_FONT_BYTES) return true; // 超大文件不做校验（保守放行）
        try (InputStream in = new FileInputStream(f)) {
            int want = (int) Math.min(len, (long) FONT_HEADER_WINDOW);
            byte[] buf = new byte[want];
            int read = 0;
            while (read < want) {
                int r = in.read(buf, read, want - read);
                if (r <= 0) break;
                read += r;
            }
            return isFontUsable(buf, len);
        } catch (Exception e) {
            return true;
        }
    }

    /** 字体字节流结构校验（字节流为完整文件时调用）。null / 无法判定返回按"非法"或"放行"见实现。 */
    public static boolean isFontUsable(byte[] d) {
        return d != null && isFontUsable(d, d.length);
    }

    /**
     * 字体结构校验。
     * @param d          文件**头部窗口**（至少 12 字节；建议 64KB）
     * @param fileLength 文件真实长度（用于表越界判断）
     */
    public static boolean isFontUsable(byte[] d, long fileLength) {
        if (d == null || d.length < 12) return false;
        if (fileLength < 12L) return false;
        int w = d.length; // 窗口长度（可能小于文件长度）

        long ver = u32(d, 0);
        // 'ttcf' 字体集合：结构与单字体不同（stb 用 GetFontOffsetForIndex 取子字体），保守放行
        if (ver == 0x74746366L) return true;
        // 只接受标准 sfnt：0x00010000(TrueType) / 'OTTO'(CFF) / 'true'(Apple)
        if (ver != 0x00010000L && ver != 0x4F54544FL && ver != 0x74727565L) return false;

        int numTables = u16(d, 4);
        if (numTables <= 0 || numTables > 512) return false;
        long dirEnd = 12L + (long) numTables * 16L;
        if (dirEnd > fileLength) return false;
        // 表目录没有完整落在窗口里 → 无法完整校验，保守放行（正常字体不会走到这里）
        if (dirEnd > w) return true;

        boolean hasHead = false, hasMaxp = false, hasCmap = false;
        boolean hasGlyf = false, hasLoca = false, hasCff = false;
        long headOff = -1, maxpOff = -1, locaLen = -1;

        for (int i = 0; i < numTables; i++) {
            int p = 12 + i * 16;
            long off = u32(d, p + 8);
            long len = u32(d, p + 12);
            if (off < 0 || len < 0) return false;
            if (off > fileLength) return false;
            if (len > fileLength - off) return false; // 表数据越界 → 明确非法（stb 会读到文件外）

            if (isTag(d, p, 'h', 'e', 'a', 'd')) {
                hasHead = true;
                headOff = off;
            } else if (isTag(d, p, 'm', 'a', 'x', 'p')) {
                hasMaxp = true;
                maxpOff = off;
            } else if (isTag(d, p, 'c', 'm', 'a', 'p')) {
                hasCmap = true;
            } else if (isTag(d, p, 'g', 'l', 'y', 'f')) {
                hasGlyf = true;
            } else if (isTag(d, p, 'l', 'o', 'c', 'a')) {
                hasLoca = true;
                locaLen = len;
            } else if (isTag(d, p, 'C', 'F', 'F', ' ')) {
                hasCff = true;
            }
        }

        // 所有 sfnt 字体都必须有 head/maxp/cmap；
        // 轮廓数据要么 CFF（OTTO），要么 glyf+loca（TrueType）
        if (!hasHead || !hasMaxp || !hasCmap) return false;
        if (!hasCff && !(hasGlyf && hasLoca)) return false;

        // 以下两项需要读表内数据：只在数据落在头部窗口内时检查，否则跳过（保守放行）
        if (headOff >= 0 && maxpOff >= 0
                && headOff + 54 <= w && maxpOff + 6 <= w) {
            int indexToLocFormat = u16(d, (int) headOff + 50);
            if (indexToLocFormat != 0 && indexToLocFormat != 1) return false; // stb 据此解析 loca
            int numGlyphs = u16(d, (int) maxpOff + 4);
            if (numGlyphs <= 0) return false;
            if (hasGlyf) {
                long need = ((long) numGlyphs + 1L) * (indexToLocFormat == 0 ? 2L : 4L);
                if (locaLen < need) return false; // loca 装不下所有字形偏移 → 必然越界
            }
        }
        return true;
    }

    // ================== 音效（ogg） ==================

    /**
     * 音效文件是否可用：只校验 Ogg 容器签名。
     * 合法的 .ogg 一定以 "OggS" + 版本 0 开头；改名文件（mp3/wav/任意文件改成 .ogg）会被挡下。
     * 采样数据本身是否正确交给 stb_vorbis（它通常报错而不是崩）。
     */
    public static boolean isSoundUsable(File f) {
        if (f == null || !f.isFile()) return false;
        long len = f.length();
        if (len < 27L || len > MAX_SOUND_BYTES) return false;
        try (InputStream in = new FileInputStream(f)) {
            byte[] h = new byte[5];
            int read = 0;
            while (read < 5) {
                int r = in.read(h, read, 5 - read);
                if (r <= 0) break;
                read += r;
            }
            if (read < 5) return false;
            return h[0] == 'O' && h[1] == 'g' && h[2] == 'g' && h[3] == 'S' && h[4] == 0;
        } catch (Exception e) {
            return true; // 读失败交给后续流程
        }
    }

    /** 本地字体是否可用：结构合法 **且** 不超过本地单文件上限（超出即无法识别 → 回退默认字体）。 */
    public static boolean isLocalFontUsable(File f) {
        return f != null && f.isFile() && f.length() > 0
                && f.length() <= getMaxLocalFileBytes() && isFontUsable(f);
    }

    /** 本地音效是否可用：Ogg 签名合法 **且** 不超过本地单文件上限（超出即无法识别 → 不播）。 */
    public static boolean isLocalSoundUsable(File f) {
        return f != null && f.isFile() && f.length() > 0
                && f.length() <= getMaxLocalFileBytes() && isSoundUsable(f);
    }

    // ================== 图片（png 背景） ==================

    /**
     * 图片（背景）**服务器/上传硬上限**：10MB、4096×4096。
     * 领域模式上传到服务器仍按这套固定上限校验（不受玩家 client-limits.json 影响）；
     * 本地/全局显示用下面可调的 getMaxLocalImageBytes() / getMaxLocalImagePixels()。
     */
    public static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;
    /** 图片像素数上限（4096×4096）：超过即"无法识别"，防"小文件解出巨图"。 */
    public static final long MAX_IMAGE_PIXELS = 4096L * 4096L;

    /**
     * 图片是否可用：文件 ≤10MB，且能读到 PNG 头时像素数 ≤ 4096×4096。
     * **只读头部 33 字节、不解码**，所以能拦住"几 KB 解出几万×几万"的压缩炸弹。
     * 拿不准（非 PNG / 读失败 / 头不完整）一律放行，交给后续流程，不误杀。
     */
    public static boolean isImageUsable(File f) {
        if (f == null || !f.isFile()) return false;
        long len = f.length();
        if (len <= 0L || len > MAX_IMAGE_BYTES) return false;
        try (InputStream in = new FileInputStream(f)) {
            byte[] h = new byte[33];
            int read = 0;
            while (read < h.length) {
                int r = in.read(h, read, h.length - read);
                if (r <= 0) break;
                read += r;
            }
            return isImageHeadUsable(h, read);
        } catch (Exception e) {
            return true;
        }
    }

    /** 图片是否可用（服务端收到整份内容后校验用；同样只读头部判断，不解码）。 */
    public static boolean isImageUsableBytes(byte[] d) {
        if (d == null || d.length <= 0 || (long) d.length > MAX_IMAGE_BYTES) return false;
        return isImageHeadUsable(d, d.length);
    }

    /** 图片头部判定（h=文件头或完整内容，read=实际可用长度）：拿不准一律放行，不误杀。 */
    private static boolean isImageHeadUsable(byte[] h, int read) {
        if (read < 24) return true; // 头不完整 → 交给后续（不误杀）
        // PNG 签名 89 50 4E 47 0D 0A 1A 0A；不是 PNG 就不在这里判尺寸
        if ((h[0] & 0xFF) != 0x89 || h[1] != 'P' || h[2] != 'N' || h[3] != 'G'
                || (h[4] & 0xFF) != 0x0D || (h[5] & 0xFF) != 0x0A
                || (h[6] & 0xFF) != 0x1A || (h[7] & 0xFF) != 0x0A) {
            return true;
        }
        // 第一个块必须是 IHDR
        if (h[12] != 'I' || h[13] != 'H' || h[14] != 'D' || h[15] != 'R') return true;
        long w = ((long) (h[16] & 0xFF) << 24) | ((long) (h[17] & 0xFF) << 16)
                | ((long) (h[18] & 0xFF) << 8) | (long) (h[19] & 0xFF);
        long hh = ((long) (h[20] & 0xFF) << 24) | ((long) (h[21] & 0xFF) << 16)
                | ((long) (h[22] & 0xFF) << 8) | (long) (h[23] & 0xFF);
        if (w <= 0 || hh <= 0) return false;
        return w * hh <= MAX_IMAGE_PIXELS;
    }

    // ================== 内部工具 ==================

    private static int u16(byte[] d, int p) {
        if (p < 0 || p + 2 > d.length) return -1;
        return ((d[p] & 0xFF) << 8) | (d[p + 1] & 0xFF);
    }

    private static long u32(byte[] d, int p) {
        if (p < 0 || p + 4 > d.length) return -1L;
        return ((long) (d[p] & 0xFF) << 24) | ((long) (d[p + 1] & 0xFF) << 16)
                | ((long) (d[p + 2] & 0xFF) << 8) | (long) (d[p + 3] & 0xFF);
    }

    private static boolean isTag(byte[] d, int p, char a, char b, char c, char e) {
        return p + 4 <= d.length && d[p] == (byte) a && d[p + 1] == (byte) b
                && d[p + 2] == (byte) c && d[p + 3] == (byte) e;
    }
}
