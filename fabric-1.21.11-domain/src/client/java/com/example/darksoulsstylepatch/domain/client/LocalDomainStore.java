package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.config.ModConfig;
import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.DomainBox;
import com.example.darksoulsstylepatch.domain.DomainBoxSet;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.minecraft.client.MinecraftClient;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 本地领域清单（磁盘缓存）。
 *
 * 定位：客户端"这台机器见过哪些领域"的持久记录，按服务器隔离存放：
 *   config/better-biome-display/cache/&lt;服务器标识&gt;/domains.json
 *
 * 与 {@link DomainManager} 的区别：
 *   DomainManager 是**内存里的当前维度活跃数据**（渲染/HUD 用）；
 *   本类只负责**落盘**，不参与任何渲染判断。
 *
 * 当前阶段（清单改造第二步）：只做"全量同步后镜像一份到磁盘"，用来验证
 * 文件结构、原子写、按服务器隔离、30 天 TTL。后续接入按需拉取时，
 * 只需把 {@link #mirrorFrom(List)} 换成增量合并即可。
 */
public final class LocalDomainStore {

    private LocalDomainStore() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** 30 天未使用即清理。 */
    public static final long TTL_MS = 30L * 24 * 60 * 60 * 1000;

    private static final String FILE_NAME = "domains.json";

    /** 当前服务器标识（变化时切换目录并重新加载）。 */
    private static String currentServerKey;
    private static File currentFile;

    /** 内存镜像：id → 记录。 */
    private static final Map<String, Stored> entries = new LinkedHashMap<>();

    // ========== 对外接口 ==========

    /**
     * 用一份完整领域列表覆盖本地清单（当前阶段：全量同步后镜像）。
     * 会自动检测服务器切换；同一服务器的已有条目保留 lastUsed。
     */
    public static void mirrorFrom(List<Domain> domains) {
        // 单机 / 房主：领域数据本来就在存档里（NBT），不需要再存一份清单。
        // 只有连远程服务器的客户端才需要本地缓存。
        MinecraftClient mc0 = MinecraftClient.getInstance();
        if (mc0 == null || mc0.isInSingleplayer()) return;

        String key = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getServerCacheKey();
        ensureLoaded(key);

        long now = System.currentTimeMillis();
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (domains != null) {
            for (Domain d : domains) {
                if (d == null || d.id == null) continue;
                String id = d.id.toString();
                seen.add(id);
                Stored old = entries.get(id);
                Stored s = fromDomain(d, now);
                // 版本没变就保留原来的 lastUsed，避免"看一眼就续命"
                if (old != null && old.updatedAt == s.updatedAt) {
                    s.lastUsed = old.lastUsed;
                }
                entries.put(id, s);
            }
        }
        // 只清理"当前维度"里本次没出现的条目 —— 全量同步只包含当前维度，
        // 不能因为切了一次维度就把其它维度的清单全删掉。
        String dim = currentDimension();
        if (dim != null) {
            entries.values().removeIf(s -> dim.equals(s.dimension) && !seen.contains(s.id));
        }

        save();
    }

    /**
     * 按 id 合并服务端推送（清单同步用）。
     *
     * 单机/房主直接跳过（领域数据在存档里，不需要本地清单）。
     * 版本更大才覆盖；withParams=false 时保留本地已有的三套参数。
     */
    public static void applySync(
            java.util.List<com.example.darksoulsstylepatch.domain.network.ManifestJson.Item> items,
            java.util.List<UUID> deletedIds) {
        MinecraftClient mc0 = MinecraftClient.getInstance();
        if (mc0 == null || mc0.isInSingleplayer()) return;
        ensureLoaded(com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getServerCacheKey());

        boolean changed = false;

        if (items != null) {
            for (com.example.darksoulsstylepatch.domain.network.ManifestJson.Item it : items) {
                if (it == null || it.domain == null || it.domain.id == null) continue;
                Domain d = it.domain;
                String id = d.id.toString();
                Stored old = entries.get(id);
                if (old != null && old.updatedAt > d.updatedAt) continue;
                if (old != null && old.updatedAt == d.updatedAt) {
                    // 版本相同：只有"本地没参数、新数据带参数"时才覆盖（补参数）
                    if (!(it.withParams && !old.hasParams)) continue;
                }

                Stored s = fromDomain(d, System.currentTimeMillis());
                if (old != null) {
                    s.lastUsed = old.lastUsed;
                    if (!it.withParams) {
                        // 没带参数 → 完全沿用本地已有的，别把下载过的参数冲掉
                        s.hasParams = old.hasParams;
                        s.textConfig = old.textConfig;
                        s.backgroundConfig = old.backgroundConfig;
                        s.soundConfig = old.soundConfig;
                    }
                }
                entries.put(id, s);
                changed = true;
            }
        }

        if (deletedIds != null) {
            for (UUID id : deletedIds) {
                if (entries.remove(id.toString()) != null) changed = true;
            }
        }

        if (changed) markDirty();
    }

    // ========== 防抖写盘 ==========
    //
    // 按需加载后，每收到一个推送/详情响应都会改内存。如果每次都同步写盘，
    // 走动加载和"第一次进领域"时会出现主线程磁盘 IO 卡顿。
    // 改成"标脏 → 攒 1 秒 → 写一次"，退世界时强制 flush。

    /** 预定写盘的时间点；0 表示当前没有待写内容。 */
    private static long saveDueAt = 0L;

    /** 标记有改动，1 秒后合并写盘。 */
    private static void markDirty() {
        saveDueAt = System.currentTimeMillis() + 1000L;
    }

    /** 每 tick 调用：到点才真正写盘。 */
    public static void tick() {
        if (saveDueAt <= 0L) return;
        if (System.currentTimeMillis() < saveDueAt) return;
        saveDueAt = 0L;
        try {
            save();
        } catch (Exception e) {
            System.err.println("[BBD] 本地清单写盘失败：" + e.getMessage());
        }
    }

    /** 立即写盘（退世界 / 切服务器时调用，避免丢失最后 1 秒的改动）。 */
    public static void flush() {
        if (saveDueAt <= 0L) return;
        saveDueAt = 0L;
        try {
            save();
        } catch (Exception ignored) {
        }
    }

    /** 更新一条（后续增量用）。 */
    public static void upsert(Domain domain, boolean hasParams) {
        if (domain == null || domain.id == null) return;
        ensureLoaded(com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getServerCacheKey());
        entries.put(domain.id.toString(), fromDomain(domain, System.currentTimeMillis()));
        save();
    }

    /** 删除一条。 */
    public static void remove(UUID id) {
        if (id == null) return;
        if (entries.remove(id.toString()) != null) {
            save();
        }
    }

    /** 本地是否有该领域的完整渲染参数。 */
    public static boolean hasParams(UUID id) {
        if (id == null) return false;
        Stored s = entries.get(id.toString());
        return s != null && s.hasParams;
    }

    /** 按 id 取本地记录（转回 Domain；无参数时三套 config 为 null）。 */
    public static Domain get(UUID id) {
        if (id == null) return null;
        Stored s = entries.get(id.toString());
        return s == null ? null : toDomain(s);
    }

    /** 全部本地记录。 */
    public static List<Domain> getAll() {
        List<Domain> out = new ArrayList<>(entries.size());
        for (Stored s : entries.values()) {
            Domain d = toDomain(s);
            if (d != null) out.add(d);
        }
        return out;
    }

    public static int size() {
        return entries.size();
    }

    /** 服务器切换时清空内存并重新加载对应目录。 */
    public static void onServerChanged(String serverKey) {
        if (serverKey == null) serverKey = "";
        if (serverKey.equals(currentServerKey)) return;
        currentServerKey = serverKey;
        entries.clear();
        currentFile = resolveFile(serverKey);
        load();
        purgeExpired();
    }

    /** 启动时清理：超过 30 天没被使用过的条目。 */
    public static int purgeExpired() {
        long cutoff = System.currentTimeMillis() - TTL_MS;
        int before = entries.size();
        entries.values().removeIf(s -> s.lastUsed > 0 && s.lastUsed < cutoff);
        int removed = before - entries.size();
        if (removed > 0) {
            System.out.println("[BBD] 本地清单清理：删除 " + removed + " 条超过 30 天未使用的领域");
            save();
        }
        return removed;
    }

    /** 当前清单文件（调试/日志用，可能为 null）。 */
    public static File currentFile() {
        return currentFile;
    }

    /** 导出"我手上有的 [id → 版本]"，用于进服上报（单机返回空）。 */
    public static java.util.Map<UUID, Long> exportVersions() {
        java.util.Map<UUID, Long> out = new java.util.LinkedHashMap<>();
        MinecraftClient mc0 = MinecraftClient.getInstance();
        if (mc0 == null || mc0.isInSingleplayer()) return out;
        ensureLoaded(com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getServerCacheKey());
        for (Stored s : entries.values()) {
            if (s == null || s.id == null || s.id.isEmpty()) continue;
            try {
                out.put(UUID.fromString(s.id), s.updatedAt);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    // ========== 内部：加载 / 保存 ==========

    private static void ensureLoaded(String serverKey) {
        if (serverKey == null) serverKey = "";
        if (serverKey.equals(currentServerKey) && currentFile != null) return;
        onServerChanged(serverKey);
    }

    /** 客户端当前所在维度；不在世界时为 null。 */
    private static String currentDimension() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.world == null) return null;
        return mc.world.getRegistryKey().getValue().toString();
    }

    private static File resolveFile(String serverKey) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return null;
        File dir = new File(mc.runDirectory,
                "config/better-biome-display/cache/" + serverKey);
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, FILE_NAME);
    }

    private static void load() {
        entries.clear();
        if (currentFile == null || !currentFile.exists()) return;
        try {
            String json = new String(Files.readAllBytes(currentFile.toPath()), StandardCharsets.UTF_8);
            List<Stored> list = GSON.fromJson(json, new TypeToken<List<Stored>>() {}.getType());
            if (list != null) {
                for (Stored s : list) {
                    if (s != null && s.id != null && !s.id.isEmpty()) {
                        entries.put(s.id, s);
                    }
                }
            }
            System.out.println("[BBD] 本地清单已加载：" + entries.size() + " 条 ← " + currentFile.getAbsolutePath());
        } catch (Exception e) {
            // 文件损坏 → 整体丢弃重建（最坏退化成"没有清单"，功能不受影响）
            System.err.println("[BBD] 本地清单读取失败（将重建）：" + e.getMessage());
            entries.clear();
            try {
                Files.deleteIfExists(currentFile.toPath());
            } catch (Exception ignored) {
            }
        }
    }

    /** 原子写：先写 .tmp，成功后替换。 */
    private static void save() {
        if (currentFile == null) return;
        File tmp = new File(currentFile.getParentFile(), FILE_NAME + ".tmp");
        try {
            List<Stored> list = new ArrayList<>(entries.values());
            String json = GSON.toJson(list);
            Files.write(tmp.toPath(), json.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), currentFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            System.err.println("[BBD] 本地清单保存失败：" + e.getMessage());
            try {
                Files.deleteIfExists(tmp.toPath());
            } catch (Exception ignored) {
            }
        }
    }

    // ========== 内部：Domain ↔ Stored ==========

    private static Stored fromDomain(Domain d, long now) {
        Stored s = new Stored();
        s.id = d.id == null ? "" : d.id.toString();
        s.name = d.name;
        s.dimension = d.dimension;
        s.updatedAt = d.updatedAt;
        s.lastUsed = now;
        s.shape = new ArrayList<>();
        if (d.shape != null) {
            for (DomainBox b : d.shape.getBoxes()) {
                s.shape.add(new int[]{b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ});
            }
        }
        s.hasParams = d.textConfig != null || d.backgroundConfig != null || d.soundConfig != null;
        s.textConfig = d.textConfig == null ? null : GSON.toJson(d.textConfig);
        s.backgroundConfig = d.backgroundConfig == null ? null : GSON.toJson(d.backgroundConfig);
        s.soundConfig = d.soundConfig == null ? null : GSON.toJson(d.soundConfig);
        return s;
    }

    private static Domain toDomain(Stored s) {
        if (s == null || s.id == null || s.id.isEmpty()) return null;
        try {
            Domain d = new Domain();
            d.id = UUID.fromString(s.id);
            d.name = s.name;
            d.dimension = s.dimension;
            d.updatedAt = s.updatedAt;
            d.createdAt = s.updatedAt;
            List<DomainBox> boxes = new ArrayList<>();
            if (s.shape != null) {
                for (int[] a : s.shape) {
                    if (a != null && a.length >= 6) {
                        boxes.add(new DomainBox(a[0], a[1], a[2], a[3], a[4], a[5]));
                    }
                }
            }
            d.shape = boxes.isEmpty() ? DomainBoxSet.empty() : new DomainBoxSet(boxes);
            if (s.textConfig != null && !s.textConfig.isEmpty()) {
                d.textConfig = GSON.fromJson(s.textConfig, ModConfig.BiomeDisplayConfig.class);
            }
            if (s.backgroundConfig != null && !s.backgroundConfig.isEmpty()) {
                d.backgroundConfig = GSON.fromJson(s.backgroundConfig, ModConfig.BiomeBackgroundConfig.class);
            }
            if (s.soundConfig != null && !s.soundConfig.isEmpty()) {
                d.soundConfig = GSON.fromJson(s.soundConfig, ModConfig.BiomeSoundConfig.class);
            }
            return d;
        } catch (Exception e) {
            System.err.println("[BBD] 本地清单条目解析失败（跳过）：" + s.id + " " + e.getMessage());
            return null;
        }
    }

    /** 磁盘结构（id + 形状 + 版本 + 参数 + 使用时间）。 */
    public static class Stored {
        public String id;
        public String name;
        public String dimension;
        /** [[minX,minY,minZ,maxX,maxY,maxZ], ...] */
        public List<int[]> shape;
        public long updatedAt;
        public long lastUsed;
        /** 三套渲染参数是否齐全。false 时下面三个为 null。 */
        public boolean hasParams;
        public String textConfig;
        public String backgroundConfig;
        public String soundConfig;
    }
}
