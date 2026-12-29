package com.example.darksoulsstylepatch.domain.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * 领域系统"服务器治理配置"（server-config.json，位于运行目录 config/better-biome-display/）。
 *
 * 与客户端全局显示配置 ModConfig（config.json）分离：
 * - 本文件是【服务端权威】配置，客户端不需要也不应加载它；
 * - 内容：限制模式开关 restrictMode（以及未来上传配额等治理项）；
 * - 所在目录同时是资源库 server_lib 的父目录。
 *
 * 双端行为（FabricLoader.getConfigDir 自动定位）：
 * - 专用服务器：运行目录 config/…/server-config.json（服主改这里）；
 * - 单机/局域网（IntegratedServer）：运行目录 = .minecraft，读同路径文件，
 *   天然支持"小服服主自愿开启限制模式"。
 */
public final class DomainServerConfig {

    private DomainServerConfig() {}

    /** config 目录（FabricLoader：客户端=.minecraft/config，专用服务器=<启动目录>/config）。 */
    public static File configDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("better-biome-display").toFile();
    }

    /** server-config.json 完整路径。 */
    public static File configFile() {
        return new File(configDir(), "server-config.json");
    }

    /** 资源库根目录：<config>/better-biome-display/server_lib。 */
    public static File serverLibRoot() {
        return new File(configDir(), "server_lib");
    }

    /** 确保目录结构存在（首次启动时调用）；server-config.json 不存在时顺手生成最新默认配置。 */
    public static void ensureDirs() {
        try {
            Files.createDirectories(configDir().toPath());
            Files.createDirectories(new File(serverLibRoot(), "fonts").toPath());
            Files.createDirectories(new File(serverLibRoot(), "backgrounds").toPath());
            Files.createDirectories(new File(serverLibRoot(), "sounds").toPath());
            if (!configFile().exists()) {
                writeDefaultConfigFile();
            }
        } catch (IOException e) {
            System.err.println("[BBD] 创建 server_lib 目录失败：" + e.getMessage());
        }
    }

    /** 写出最新默认 server-config.json（仅文件不存在时调用）。 */
    private static void writeDefaultConfigFile() {
        try {
            JsonObject obj = new JsonObject();
            obj.addProperty("restrictMode", false);
            obj.addProperty("debugLog", false);
            JsonObject q = new JsonObject();
            q.addProperty("enabled", true);
            q.addProperty("maxTotalBytesPerPlayer", 50L * 1024 * 1024);
            q.addProperty("maxFilesPerPlayer", 24);
            q.addProperty("maxSingleFileBytes", 20L * 1024 * 1024);
            JsonObject fq = new JsonObject();
            fq.addProperty("maxTotalBytesPerPlayer", 30L * 1024 * 1024);
            fq.addProperty("maxFilesPerPlayer", 4);
            q.add("font", fq);
            JsonObject bq = new JsonObject();
            bq.addProperty("maxTotalBytesPerPlayer", 10L * 1024 * 1024);
            bq.addProperty("maxFilesPerPlayer", 10);
            q.add("background", bq);
            JsonObject sq = new JsonObject();
            sq.addProperty("maxTotalBytesPerPlayer", 10L * 1024 * 1024);
            sq.addProperty("maxFilesPerPlayer", 10);
            q.add("sound", sq);
            obj.add("uploadQuota", q);
            Files.write(configFile().toPath(), GSON.toJson(obj).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            System.out.println("[BBD] 已生成默认 server-config.json："
                    + "总 50MB/24 个（字体 30MB/4、背景 10MB/10、音效 10MB/10）");
        } catch (Exception e) {
            System.err.println("[BBD] 生成默认 server-config.json 失败：" + e.getMessage());
        }
    }

    // ========== 内存缓存 + 落盘 ==========

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** 限制模式开关（默认关闭 = 自由模式）。 */
    private static boolean restrictMode = false;

    /** 诊断日志（输出完整参数，测试期用）。默认关。 */
    private static boolean debugLog = false;

    // ========== 玩家自定义文件上传配额 ==========
    /** 是否启用上传配额（默认开启）。 */
    private static boolean uploadQuotaEnabled = true;
    /** 每个玩家三类上传文件合计的字节上限（默认 50MB；服主可在 server-config.json 调整）。 */
    private static long uploadQuotaMaxTotalBytes = 50L * 1024 * 1024;
    /** 每个玩家三类上传文件合计的数量上限（默认 24 = 4+10+10）。 */
    private static int uploadQuotaMaxFiles = 24;
    /** 单个文件大小上限（字节，默认 20MB，与协议分块上限一致）。 */
    private static long uploadQuotaMaxSingleFileBytes = 20L * 1024 * 1024;
    /** 分类型字节上限：字体 30MB + 背景 10MB + 音效 10MB = 总 50MB。 */
    private static long uploadQuotaFontMaxBytes = 30L * 1024 * 1024;
    private static long uploadQuotaBackgroundMaxBytes = 10L * 1024 * 1024;
    private static long uploadQuotaSoundMaxBytes = 10L * 1024 * 1024;
    /** 分类型数量上限：字体 4 + 背景 10 + 音效 10 = 总 24。 */
    private static int uploadQuotaFontMaxFiles = 4;
    private static int uploadQuotaBackgroundMaxFiles = 10;
    private static int uploadQuotaSoundMaxFiles = 10;

    /** 是否已从磁盘加载过（避免每次读文件）。 */
    private static boolean loaded = false;

    private static void resetQuotaDefaults() {
        uploadQuotaEnabled = true;
        uploadQuotaMaxTotalBytes = 50L * 1024 * 1024;
        uploadQuotaMaxFiles = 24;
        uploadQuotaMaxSingleFileBytes = 20L * 1024 * 1024;
        uploadQuotaFontMaxBytes = 30L * 1024 * 1024;
        uploadQuotaBackgroundMaxBytes = 10L * 1024 * 1024;
        uploadQuotaSoundMaxBytes = 10L * 1024 * 1024;
        uploadQuotaFontMaxFiles = 4;
        uploadQuotaBackgroundMaxFiles = 10;
        uploadQuotaSoundMaxFiles = 10;
    }

    private static long readJsonLong(JsonObject o, String key, long def) {
        try {
            if (o != null && o.has(key) && o.get(key).isJsonPrimitive()) {
                return o.get(key).getAsLong();
            }
        } catch (Exception ignored) {
        }
        return def;
    }

    private static int readJsonInt(JsonObject o, String key, int def) {
        try {
            if (o != null && o.has(key) && o.get(key).isJsonPrimitive()) {
                return o.get(key).getAsInt();
            }
        } catch (Exception ignored) {
        }
        return def;
    }

    /** 读取配置（内存缓存，仅首次读盘）。 */
    private static void load() {
        if (loaded) return;
        loaded = true;
        restrictMode = false;
        resetQuotaDefaults();
        boolean oldQuotaFormat = false;
        try {
            File f = configFile();
            if (f.exists()) {
                JsonObject obj = JsonParser.parseString(new String(Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8))
                        .getAsJsonObject();
                if (obj.has("restrictMode") && obj.get("restrictMode").isJsonPrimitive()) {
                    restrictMode = obj.get("restrictMode").getAsBoolean();
                }
                if (obj.has("debugLog") && obj.get("debugLog").isJsonPrimitive()) {
                    debugLog = obj.get("debugLog").getAsBoolean();
                }
                if (obj.has("uploadQuota") && obj.get("uploadQuota").isJsonObject()) {
                    JsonObject q = obj.getAsJsonObject("uploadQuota");
                    if (q.has("enabled") && q.get("enabled").isJsonPrimitive()) {
                        uploadQuotaEnabled = q.get("enabled").getAsBoolean();
                    }
                    boolean hasPerType = q.has("font") && q.get("font").isJsonObject()
                            && q.has("background") && q.get("background").isJsonObject()
                            && q.has("sound") && q.get("sound").isJsonObject();
                    if (!hasPerType) {
                        // 旧版格式（只有总配额字段）→ 迁移为新默认值（下面会写回磁盘）
                        oldQuotaFormat = true;
                    } else {
                        uploadQuotaMaxTotalBytes = readJsonLong(q, "maxTotalBytesPerPlayer", uploadQuotaMaxTotalBytes);
                        uploadQuotaMaxFiles = readJsonInt(q, "maxFilesPerPlayer", uploadQuotaMaxFiles);
                        uploadQuotaMaxSingleFileBytes = readJsonLong(q, "maxSingleFileBytes", uploadQuotaMaxSingleFileBytes);
                        JsonObject fq = q.getAsJsonObject("font");
                        JsonObject bq = q.getAsJsonObject("background");
                        JsonObject sq = q.getAsJsonObject("sound");
                        uploadQuotaFontMaxBytes = readJsonLong(fq, "maxTotalBytesPerPlayer", uploadQuotaFontMaxBytes);
                        uploadQuotaFontMaxFiles = readJsonInt(fq, "maxFilesPerPlayer", uploadQuotaFontMaxFiles);
                        uploadQuotaBackgroundMaxBytes = readJsonLong(bq, "maxTotalBytesPerPlayer", uploadQuotaBackgroundMaxBytes);
                        uploadQuotaBackgroundMaxFiles = readJsonInt(bq, "maxFilesPerPlayer", uploadQuotaBackgroundMaxFiles);
                        uploadQuotaSoundMaxBytes = readJsonLong(sq, "maxTotalBytesPerPlayer", uploadQuotaSoundMaxBytes);
                        uploadQuotaSoundMaxFiles = readJsonInt(sq, "maxFilesPerPlayer", uploadQuotaSoundMaxFiles);
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 读取 server-config.json 失败（按默认处理）：" + e.getMessage());
        }
        if (oldQuotaFormat) {
            try {
                save();
                System.out.println("[BBD] server-config.json 旧配额格式已迁移为新默认："
                        + "总 50MB/24 个（字体 30MB/4、背景 10MB/10、音效 10MB/10）");
            } catch (Exception ignored) {
            }
        }
        // 诊断日志开关只增不减（-Dbbd.diag=true 打开后不会被配置关掉）
        com.example.darksoulsstylepatch.util.BbdLog.setDiagnostics(debugLog);
    }

    /** 诊断日志是否开启。 */
    public static boolean isDebugLog() {
        load();
        return debugLog;
    }

    /** 保存配置到磁盘（指令 on/off 时调用）。 */
    public static void save() {
        ensureDirs();
        try {
            JsonObject obj = new JsonObject();
            obj.addProperty("restrictMode", restrictMode);
            obj.addProperty("debugLog", debugLog);
            JsonObject q = new JsonObject();
            q.addProperty("enabled", uploadQuotaEnabled);
            q.addProperty("maxTotalBytesPerPlayer", uploadQuotaMaxTotalBytes);
            q.addProperty("maxFilesPerPlayer", uploadQuotaMaxFiles);
            q.addProperty("maxSingleFileBytes", uploadQuotaMaxSingleFileBytes);
            JsonObject fq = new JsonObject();
            fq.addProperty("maxTotalBytesPerPlayer", uploadQuotaFontMaxBytes);
            fq.addProperty("maxFilesPerPlayer", uploadQuotaFontMaxFiles);
            q.add("font", fq);
            JsonObject bq = new JsonObject();
            bq.addProperty("maxTotalBytesPerPlayer", uploadQuotaBackgroundMaxBytes);
            bq.addProperty("maxFilesPerPlayer", uploadQuotaBackgroundMaxFiles);
            q.add("background", bq);
            JsonObject sq = new JsonObject();
            sq.addProperty("maxTotalBytesPerPlayer", uploadQuotaSoundMaxBytes);
            sq.addProperty("maxFilesPerPlayer", uploadQuotaSoundMaxFiles);
            q.add("sound", sq);
            obj.add("uploadQuota", q);
            Files.write(configFile().toPath(), GSON.toJson(obj).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            System.err.println("[BBD] 保存 server-config.json 失败：" + e.getMessage());
        }
    }

    /** 是否启用玩家自定义文件上传配额。 */
    public static boolean isUploadQuotaEnabled() {
        load();
        return uploadQuotaEnabled;
    }

    /** 每玩家自定义文件总占用上限（字节）。 */
    public static long getUploadQuotaMaxTotalBytes() {
        load();
        return uploadQuotaMaxTotalBytes;
    }

    /** 每玩家自定义文件数量上限。 */
    public static int getUploadQuotaMaxFiles() {
        load();
        return uploadQuotaMaxFiles;
    }

    /** 单文件大小上限（字节）。 */
    public static long getUploadQuotaMaxSingleFileBytes() {
        load();
        return uploadQuotaMaxSingleFileBytes;
    }

    /** 某类型上传文件的字节上限（0/负数=不单独限制）。 */
    public static long getUploadQuotaTypeMaxBytes(com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType type) {
        load();
        if (type == com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT) return uploadQuotaFontMaxBytes;
        if (type == com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND) return uploadQuotaBackgroundMaxBytes;
        if (type == com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND) return uploadQuotaSoundMaxBytes;
        return 0L;
    }

    /** 某类型上传文件的数量上限（0/负数=不单独限制）。 */
    public static int getUploadQuotaTypeMaxFiles(com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType type) {
        load();
        if (type == com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT) return uploadQuotaFontMaxFiles;
        if (type == com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND) return uploadQuotaBackgroundMaxFiles;
        if (type == com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND) return uploadQuotaSoundMaxFiles;
        return 0;
    }

    /** 是否处于限制模式（读 server-config）。 */
    public static boolean isRestrictMode() {
        load();
        return restrictMode;
    }

    /** 设置限制模式开关并落盘。 */
    public static void setRestrictMode(boolean on) {
        load();
        restrictMode = on;
        save();
    }

    /**
     * 重新从磁盘读取 server-config.json。
     * 用途：服主直接手改了 JSON（配额/开关）后，在游戏内用 /domain restrict reload 立即生效，无需重启服务器。
     */
    public static void reload() {
        loaded = false;
        load();
    }

    /**
     * 服务器当前是否应执行限制模式（限制上传通道等）。
     * 只要 server-config 开了限制即返回 true（专用服务器与局域网均适用）。
     * 纯单机（不开局域网）时通常不开启本配置；即使开启，本机玩家显示有本地 config 兜底，
     * 不影响自用（也便于单人预览 server_lib 效果），无需特殊豁免。
     */
    /** 上次判定的结果，仅用于"状态变化时才打日志"。 */
    private static Boolean lastRestrictResult = null;

    public static boolean restrictActiveForServer(net.minecraft.server.MinecraftServer server) {
        // 判定本身是纯内存判断，成本可忽略；这里每个资源包都会走一次，不能省。
        boolean result = isRestrictMode() && server != null;

        // 日志只在"结果发生变化"时输出一次：正常运行时一条都不打，
        // 否则上传 4MB 字体（64 块）会瞬间刷出 64 条同样的日志。
        if (com.example.darksoulsstylepatch.util.BbdLog.isDiagEnabled()
                && (lastRestrictResult == null || lastRestrictResult != result)) {
            lastRestrictResult = result;
            com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 限制模式生效=" + result
                    + (server == null ? "（server=null）"
                    : "（单机=" + server.isSingleplayer() + " isRemote=" + server.isRemote() + "）"));
        }
        return result;
    }
}
