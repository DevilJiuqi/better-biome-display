package com.example.darksoulsstylepatch.domain.server;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.network.DomainPayloads;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 服务端"玩家自定义文件"归属登记 + 上传配额（同名共存）。
 *
 * 记账文件：&lt;存档&gt;/better-biome-display/uploads.json
 *   { "&lt;type&gt;/&lt;逻辑名&gt;/&lt;内容哈希&gt;": "&lt;上传者UUID&gt;" }
 *
 * 为什么键里带哈希：A 与 B 可以各有一份**同名但内容不同**的文件（例如各自的"仿宋.ttf"）。
 * 存储文件名是"名字__哈希.ext"，所以靠哈希就能区分谁是谁的 → 下载按 (名字+上传者) 精确取，
 * 不会再出现"B 上传同名就把 A 的文件删掉/顶掉"。
 *
 * 兼容旧账本（"&lt;type&gt;/&lt;逻辑名&gt;": "&lt;UUID&gt;"，无哈希）：加载时归入 LEGACY 表，
 * 这类老文件仍按名字解析，不影响旧存档继续使用。
 *
 * 配额项见 server-config.json 的 uploadQuota：
 *   enabled / maxTotalBytesPerPlayer / maxFilesPerPlayer / maxSingleFileBytes
 *   font / background / sound 各自的 maxTotalBytesPerPlayer、maxFilesPerPlayer
 *   （0 或负数表示该项不限制）
 *
 * 淘汰规则：
 *   - 只从当前上传类型（同玩家）里淘汰，三类互不干扰；
 *   - 字体按"纯缓存"处理，不看领域引用，按上传时间从早到晚淘汰；
 *   - 背景/音效保护仍被全服任何领域引用的文件，只淘汰无引用的，按上传时间从早到晚；
 *   - 如果候选删完仍放不下（都被引用/上限本身比新文件还小）→ 一个都不删，直接拒绝；
 *   - 同一玩家同类同名重传由 save() 替换旧文件，单独按差值计算，不作淘汰候选。
 */
public final class DomainUploadRegistry {

    private DomainUploadRegistry() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final DomainPayloads.ResourceType[] UPLOAD_TYPES = {
            DomainPayloads.ResourceType.FONT,
            DomainPayloads.ResourceType.BACKGROUND,
            DomainPayloads.ResourceType.SOUND
    };

    /** key = "&lt;type&gt;/&lt;逻辑名&gt;/&lt;哈希&gt;" → 上传者 UUID 字符串。 */
    private static final Map<String, String> OWNERS = new HashMap<>();
    /** 旧格式登记：key = "&lt;type&gt;/&lt;逻辑名&gt;" → 上传者（无哈希，按名字解析的老文件）。 */
    private static final Map<String, String> LEGACY_OWNERS = new HashMap<>();

    /** 已加载的存档根路径（换存档时重新加载）。 */
    private static String loadedRoot = null;

    /** 一次上传的配额计划。allowed=false 时 evictFiles 恒为空（不够就一个都不删）。 */
    public static final class QuotaPlan {
        public final boolean allowed;
        public final List<File> evictFiles;

        public QuotaPlan(boolean allowed, List<File> evictFiles) {
            this.allowed = allowed;
            this.evictFiles = evictFiles;
        }

        public static QuotaPlan allow(List<File> evict) {
            return new QuotaPlan(true, evict);
        }

        public static QuotaPlan reject() {
            return new QuotaPlan(false, java.util.Collections.emptyList());
        }
    }

    /** 被删除（淘汰/过期清理）的上传资源信息，用于通知客户端清掉上传指纹。 */
    public static final class EvictedInfo {
        public final DomainPayloads.ResourceType type;
        public final String name;

        public EvictedInfo(DomainPayloads.ResourceType type, String name) {
            this.type = type;
            this.name = name;
        }
    }

    private static String key(DomainPayloads.ResourceType type, String name, String hash) {
        return type.name() + "/" + name + "/" + (hash == null ? "" : hash);
    }

    private static String legacyKey(DomainPayloads.ResourceType type, String name) {
        return type.name() + "/" + name;
    }

    private static File fileOf(ServerWorld world) {
        return new File(DomainResourceStore.getResourceRoot(world), "uploads.json");
    }

    private static void ensureLoaded(ServerWorld world) {
        if (world == null) return;
        String root = DomainResourceStore.getResourceRoot(world).getAbsolutePath();
        if (root.equals(loadedRoot)) return;
        OWNERS.clear();
        LEGACY_OWNERS.clear();
        loadedRoot = root;
        try {
            File f = fileOf(world);
            if (f.exists()) {
                JsonObject obj = JsonParser.parseString(
                        new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
                for (Map.Entry<String, com.google.gson.JsonElement> e : obj.entrySet()) {
                    if (!e.getValue().isJsonPrimitive()) continue;
                    String k = e.getKey();
                    String v = e.getValue().getAsString();
                    // 新格式 type/name/hash（3 段）→ OWNERS；旧格式 type/name（2 段）→ LEGACY
                    if (k.split("/").length >= 3) {
                        OWNERS.put(k, v);
                    } else {
                        LEGACY_OWNERS.put(k, v);
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 读取上传登记失败（按空处理）：" + e.getMessage());
        }
    }

    private static void persist(ServerWorld world) {
        try {
            JsonObject obj = new JsonObject();
            for (Map.Entry<String, String> e : LEGACY_OWNERS.entrySet()) {
                obj.addProperty(e.getKey(), e.getValue());
            }
            for (Map.Entry<String, String> e : OWNERS.entrySet()) {
                obj.addProperty(e.getKey(), e.getValue());
            }
            Files.write(fileOf(world).toPath(), GSON.toJson(obj).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            System.err.println("[BBD] 保存上传登记失败：" + e.getMessage());
        }
    }

    /** 登记某（逻辑名+哈希）文件的上传者。 */
    public static void put(ServerWorld world, DomainPayloads.ResourceType type, String name, String hash, UUID owner) {
        if (world == null || owner == null || name == null || name.isEmpty()) return;
        if (hash == null || hash.isEmpty()) return;
        ensureLoaded(world);
        OWNERS.put(key(type, name, hash), owner.toString());
        persist(world);
    }

    /** 删除某文件的归属登记（文件被配额淘汰或清理时调用）。 */
    public static void forget(ServerWorld world, DomainPayloads.ResourceType type, String name, String hash) {
        if (world == null || type == null || name == null || name.isEmpty()) return;
        ensureLoaded(world);
        boolean changed;
        if (hash == null || hash.isEmpty()) {
            changed = LEGACY_OWNERS.remove(legacyKey(type, name)) != null;
        } else {
            changed = OWNERS.remove(key(type, name, hash)) != null;
        }
        if (changed) persist(world);
    }

    /** 清空全部登记（开启限制模式清除玩家上传文件时调用）。 */
    public static void clearAll(ServerWorld world) {
        if (world == null) return;
        ensureLoaded(world);
        OWNERS.clear();
        LEGACY_OWNERS.clear();
        persist(world);
    }

    /** 某个具体文件（逻辑名+哈希）的上传者（无登记返回 null）。 */
    public static UUID ownerOfFile(ServerWorld world, DomainPayloads.ResourceType type, String name, String hash) {
        if (world == null || name == null || name.isEmpty()) return null;
        ensureLoaded(world);
        String s = (hash == null || hash.isEmpty())
                ? LEGACY_OWNERS.get(legacyKey(type, name))
                : OWNERS.get(key(type, name, hash));
        if (s == null) return null;
        try {
            return UUID.fromString(s);
        } catch (Exception e) {
            return null;
        }
    }

    /** 某上传者在某逻辑名下当前有效的文件哈希（同名共存：可能有多个，取磁盘上存在且最新的）。 */
    public static String hashOf(ServerWorld world, DomainPayloads.ResourceType type, String name, String owner) {
        if (world == null || owner == null || owner.isEmpty() || name == null || name.isEmpty()) return null;
        ensureLoaded(world);
        String prefix = type.name() + "/" + name + "/";
        String bestHash = null;
        long bestTime = -1L;
        for (Map.Entry<String, String> e : OWNERS.entrySet()) {
            if (!e.getKey().startsWith(prefix)) continue;
            if (!owner.equals(e.getValue())) continue;
            String hash = e.getKey().substring(prefix.length());
            File f = DomainResourceStore.storedFileOf(world, type, name, hash);
            if (f == null) continue;
            if (f.lastModified() > bestTime) {
                bestTime = f.lastModified();
                bestHash = hash;
            }
        }
        return bestHash;
    }

    /** 磁盘文件对应上传者 UUID 字符串（无登记返回 null）。调用前需 ensureLoaded。 */
    private static String ownerIdOfStoredFile(DomainPayloads.ResourceType type, File f) {
        String logical = DomainResourceStore.logicalNameOf(f.getName());
        if (logical.isEmpty()) return null;
        String hash = DomainResourceStore.hashOfStoredName(f.getName());
        if (hash == null || hash.isEmpty()) {
            return LEGACY_OWNERS.get(legacyKey(type, logical));
        }
        return OWNERS.get(key(type, logical, hash));
    }

    /** 某玩家某类型当前占用：[0]=字节数，[1]=文件数（按磁盘真实存在且有归属的文件统计）。 */
    public static long[] usageOfType(ServerWorld world, UUID owner, DomainPayloads.ResourceType type) {
        if (world == null || owner == null || type == null) return new long[]{0L, 0L};
        ensureLoaded(world);
        long bytes = 0L;
        long files = 0L;
        String me = owner.toString();
        for (File f : DomainResourceStore.listTypeFiles(world, type)) {
            String ownerId = ownerIdOfStoredFile(type, f);
            if (!me.equals(ownerId)) continue;
            bytes += f.length();
            files++;
        }
        return new long[]{bytes, files};
    }

    /** 某玩家当前总占用（字体+背景+音效）：[0]=字节数，[1]=文件数（按磁盘真实存在的文件统计）。 */
    public static long[] usageOf(ServerWorld world, UUID owner) {
        if (world == null || owner == null) return new long[]{0L, 0L};
        long bytes = 0L;
        long files = 0L;
        for (DomainPayloads.ResourceType t : UPLOAD_TYPES) {
            long[] u = usageOfType(world, owner, t);
            bytes += u[0];
            files += u[1];
        }
        return new long[]{bytes, files};
    }

    /** 全服所有维度里仍被领域引用的 背景/音效 逻辑名集合。 */
    private static Set<String> referencedNames(ServerWorld world, DomainPayloads.ResourceType type) {
        Set<String> set = new HashSet<>();
        if (world == null) return set;
        MinecraftServer server = world.getServer();
        if (server != null) {
            for (ServerWorld w : server.getWorlds()) {
                collectReferenced(w, type, set);
            }
        } else {
            collectReferenced(world, type, set);
        }
        return set;
    }

    private static void collectReferenced(ServerWorld world, DomainPayloads.ResourceType type, Set<String> out) {
        if (world == null) return;
        try {
            for (Domain d : DomainService.getStorage(world).getAll()) {
                if (d == null) continue;
                if (type == DomainPayloads.ResourceType.BACKGROUND) {
                    String img = d.backgroundConfig != null ? d.backgroundConfig.selectedImage : null;
                    if (img != null && !img.isEmpty() && !"空".equals(img)) out.add(img);
                } else if (type == DomainPayloads.ResourceType.SOUND) {
                    String snd = d.soundConfig != null ? d.soundConfig.selectedSound : null;
                    if (snd != null && !snd.isEmpty() && !"无".equals(snd)) out.add(snd);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static boolean fits(long typeBytes, long typeFiles, long totalBytes, long totalFiles,
                                long maxTypeBytes, int maxTypeFiles, long maxTotal, int maxFiles) {
        if (maxTypeBytes > 0 && typeBytes > maxTypeBytes) return false;
        if (maxTypeFiles > 0 && typeFiles > maxTypeFiles) return false;
        if (maxTotal > 0 && totalBytes > maxTotal) return false;
        if (maxFiles > 0 && totalFiles > maxFiles) return false;
        return true;
    }

    /**
     * 上传前配额计划（最后一块到达、准备写盘前调用）。
     * 本方法不删除任何文件；调用方应先写新文件成功，再按 plan.evictFiles 删除旧文件。
     */
    public static QuotaPlan planUpload(ServerWorld world, UUID owner, DomainPayloads.ResourceType type,
                                       String name, long incomingBytes) {
        List<File> none = java.util.Collections.emptyList();
        if (world == null || owner == null || type == null) return QuotaPlan.allow(none);
        if (!DomainServerConfig.isUploadQuotaEnabled()) return QuotaPlan.allow(none);

        long maxSingle = DomainServerConfig.getUploadQuotaMaxSingleFileBytes();
        if (maxSingle > 0 && incomingBytes > maxSingle) return QuotaPlan.reject();

        long maxTotal = DomainServerConfig.getUploadQuotaMaxTotalBytes();
        int maxFiles = DomainServerConfig.getUploadQuotaMaxFiles();
        long maxTypeBytes = DomainServerConfig.getUploadQuotaTypeMaxBytes(type);
        int maxTypeFiles = DomainServerConfig.getUploadQuotaTypeMaxFiles(type);

        // 连新文件本身都放不进对应上限：删多少都没用，直接拒绝（避免误删旧文件）
        if (maxTypeBytes > 0 && incomingBytes > maxTypeBytes) return QuotaPlan.reject();
        if (maxTotal > 0 && incomingBytes > maxTotal) return QuotaPlan.reject();

        ensureLoaded(world);
        String me = owner.toString();
        String safe = DomainResourceStore.sanitizeName(name == null ? "" : name);

        long[] typeUsage = usageOfType(world, owner, type);
        long[] totalUsage = usageOf(world, owner);

        // 同名重传：save() 会删掉自己名下的同名旧文件（以及无归属旧文件），这里先扣掉自己那份
        long replacedOwnBytes = 0L;
        long replacedOwnCount = 0L;
        for (File f : DomainResourceStore.listTypeFiles(world, type)) {
            if (!DomainResourceStore.logicalNameOf(f.getName()).equals(safe)) continue;
            if (me.equals(ownerIdOfStoredFile(type, f))) {
                replacedOwnBytes += f.length();
                replacedOwnCount++;
            }
        }

        long typeBytes = typeUsage[0] - replacedOwnBytes + incomingBytes;
        long typeFiles = typeUsage[1] - replacedOwnCount + 1L;
        long totalBytes = totalUsage[0] - replacedOwnBytes + incomingBytes;
        long totalFiles = totalUsage[1] - replacedOwnCount + 1L;

        if (fits(typeBytes, typeFiles, totalBytes, totalFiles,
                maxTypeBytes, maxTypeFiles, maxTotal, maxFiles)) {
            return QuotaPlan.allow(none);
        }

        // 候选：该玩家名下的同类型文件；排除同名重传（由 save 替换）；
        // 字体不看引用（纯缓存，随时可清）；背景/音效保护全服仍被引用的文件
        Set<String> referenced = (type == DomainPayloads.ResourceType.FONT) ? null : referencedNames(world, type);
        List<File> candidates = new ArrayList<>();
        for (File f : DomainResourceStore.listTypeFiles(world, type)) {
            String logical = DomainResourceStore.logicalNameOf(f.getName());
            if (logical.isEmpty()) continue;
            if (!me.equals(ownerIdOfStoredFile(type, f))) continue;
            if (logical.equals(safe)) continue;
            if (referenced != null && referenced.contains(logical)) continue;
            candidates.add(f);
        }
        candidates.sort(java.util.Comparator.comparingLong(File::lastModified)
                .thenComparing(File::getName));

        List<File> evict = new ArrayList<>();
        for (File f : candidates) {
            long sz = f.length();
            typeBytes -= sz;
            typeFiles -= 1L;
            totalBytes -= sz;
            totalFiles -= 1L;
            evict.add(f);
            if (fits(typeBytes, typeFiles, totalBytes, totalFiles,
                    maxTypeBytes, maxTypeFiles, maxTotal, maxFiles)) {
                return QuotaPlan.allow(evict);
            }
        }
        // 全部候选删完还不够 → 一个都不删，由调用方拒绝并提示
        return QuotaPlan.reject();
    }
}
