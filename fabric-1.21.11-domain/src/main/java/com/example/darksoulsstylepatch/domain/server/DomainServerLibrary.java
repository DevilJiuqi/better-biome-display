package com.example.darksoulsstylepatch.domain.server;

import com.example.darksoulsstylepatch.domain.network.DomainPayloads;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务器资源库（server_lib）懒扫描器。
 *
 * 目录：config/better-biome-display/server_lib/{fonts,backgrounds,sounds}
 * 服主直接把文件放进对应目录即入库；文件名随意，扫描时"去扩展名"作为逻辑名
 * （与全局 config 目录扫描规则一致，玩家不用管后缀格式）。
 *
 * 懒扫描：不做 watch/高频轮询。每次访问时比对"目录指纹"（每个文件的长度+修改时间+名字），
 * 变了才重新扫描；不变直接返回缓存。服主增删/替换文件后，玩家下次打开界面/下载即生效
 * （或 /domain restrict reload 强制重扫）。
 *
 * 同逻辑名冲突：多个文件同逻辑名 → 只取修改时间最新的一个，并在服务端日志警告一次。
 */
public final class DomainServerLibrary {

    private DomainServerLibrary() {}

    /** 子目录映射：资源类型 → server_lib 下的子目录名。 */
    private static String subDirOf(DomainPayloads.ResourceType type) {
        switch (type) {
            case FONT: return "fonts";
            case BACKGROUND: return "backgrounds";
            case SOUND: return "sounds";
            default: return "fonts";
        }
    }

    /** 某类型对应的 server_lib 目录。 */
    public static File typeDir(DomainPayloads.ResourceType type) {
        return new File(DomainServerConfig.serverLibRoot(), subDirOf(type));
    }

    // ========== 懒扫描缓存 ==========

    /** 目录指纹（判定文件是否变化，避免每次重扫）。key = type.name()。 */
    private static final Map<String, String> DIR_FINGERPRINT = new HashMap<>();

    /** 扫描结果缓存：逻辑名 → 文件。key = type.name()。 */
    private static final Map<String, Map<String, File>> SCAN_CACHE = new HashMap<>();

    /** 同逻辑名冲突已警告的记录（避免同一名字每次扫描都刷屏）。key = type.name()+"|"+逻辑名。 */
    private static final java.util.Set<String> WARNED_DUP = new java.util.HashSet<>();

    /**
     * 计算目录指纹：目录内所有普通文件的 名字 + 长度 + lastModified 拼接后哈希。
     * 任何文件增删/改名/内容替换（长度或 mtime 变）都会改变指纹。
     */
    private static String fingerprint(File dir) {
        StringBuilder sb = new StringBuilder();
        File[] files = dir.listFiles();
        if (files != null) {
            List<String> names = new ArrayList<>();
            for (File f : files) {
                if (f.isFile()) names.add(f.getName());
            }
            Collections.sort(names); // 稳定顺序
            for (String n : names) {
                File f = new File(dir, n);
                sb.append(n).append(':').append(f.length()).append(':').append(f.lastModified()).append(';');
            }
        }
        return sb.toString();
    }

    /** 重扫某类型目录（返回逻辑名→文件映射；同逻辑名取最新，冲突警告一次）。 */
    private static Map<String, File> rescan(DomainPayloads.ResourceType type) {
        File dir = typeDir(type);
        Map<String, File> result = new HashMap<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) continue;
                String logical = logicalNameOf(f.getName());
                if (logical.isEmpty()) continue;
                File existing = result.get(logical);
                if (existing == null || f.lastModified() > existing.lastModified()) {
                    result.put(logical, f);
                }
            }
        }
        // 同逻辑名冲突（存在两个不同文件都映射到同一逻辑名且非同一文件）→ 警告一次
        // （rescan 已按最新覆盖，这里检测“目录里确实有多个文件同名逻辑名”）
        File[] all = dir.listFiles();
        if (all != null) {
            Map<String, Integer> count = new HashMap<>();
            for (File f : all) {
                if (!f.isFile()) continue;
                String logical = logicalNameOf(f.getName());
                count.merge(logical, 1, Integer::sum);
            }
            for (Map.Entry<String, Integer> e : count.entrySet()) {
                if (e.getValue() > 1) {
                    String key = type.name() + "|" + e.getKey();
                    if (WARNED_DUP.add(key)) {
                        System.err.println("[BBD] server_lib 资源库警告：逻辑名 \"" + e.getKey()
                                + "\" 对应 " + e.getValue() + " 个文件（已取最新），请服主清理重名。目录："
                                + dir.getAbsolutePath());
                    }
                }
            }
        }
        return result;
    }

    /** 获取某类型资源库扫描结果（懒：指纹未变直接返回缓存）。 */
    private static Map<String, File> scanned(DomainPayloads.ResourceType type) {
        File dir = typeDir(type);
        try {
            Files.createDirectories(dir.toPath());
        } catch (IOException ignored) {
        }
        String fp = fingerprint(dir);
        String prev = DIR_FINGERPRINT.get(type.name());
        if (prev != null && prev.equals(fp)) {
            Map<String, File> cached = SCAN_CACHE.get(type.name());
            if (cached != null) return cached;
        }
        Map<String, File> fresh = rescan(type);
        DIR_FINGERPRINT.put(type.name(), fp);
        SCAN_CACHE.put(type.name(), fresh);
        return fresh;
    }

    /** 强制重新扫描（/domain restrict reload 调用）。 */
    public static void reload() {
        DIR_FINGERPRINT.clear();
        SCAN_CACHE.clear();
        for (DomainPayloads.ResourceType t : new DomainPayloads.ResourceType[]{
                DomainPayloads.ResourceType.FONT,
                DomainPayloads.ResourceType.BACKGROUND,
                DomainPayloads.ResourceType.SOUND}) {
            scanned(t);
        }
    }

    /** 服务器上当前是否已有该逻辑名（restrict 生效时客户端拉清单也用它判断本地 vs 库）。 */
    public static boolean exists(DomainPayloads.ResourceType type, String logicalName) {
        if (logicalName == null || logicalName.isEmpty()) return false;
        return scanned(type).containsKey(logicalName);
    }

    /** 返回某类型的全部逻辑名（已去重、已过滤重名）。 */
    public static List<String> listNames(DomainPayloads.ResourceType type) {
        List<String> names = new ArrayList<>(scanned(type).keySet());
        names.sort(String::compareToIgnoreCase); // A-Z 排序
        return names;
    }

    /** 取某逻辑名对应的实际文件；不存在返回 null。 */
    public static File fileOf(DomainPayloads.ResourceType type, String logicalName) {
        if (logicalName == null || logicalName.isEmpty()) return null;
        return scanned(type).get(logicalName);
    }

    /** 从文件名提取逻辑名：去最后一个扩展名（与全局 config 扫描一致）。 */
    public static String logicalNameOf(String fileName) {
        if (fileName == null) return "";
        int idx = fileName.lastIndexOf('.');
        return idx > 0 ? fileName.substring(0, idx) : fileName;
    }

    // ========== 下载辅助（内容哈希） ==========

    /** 计算文件内容 md5（hex 小写）。用于清单里的 hash 字段。 */
    public static String md5(File f) {
        if (f == null || !f.exists()) return "";
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] data = Files.readAllBytes(f.toPath());
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest(data)) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
