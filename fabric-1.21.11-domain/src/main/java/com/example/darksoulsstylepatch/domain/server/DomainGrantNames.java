package com.example.darksoulsstylepatch.domain.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 授权玩家名字缓存（服务端）。
 *
 * 用途：`/domain shares` 要能显示"被授权但已离线"的玩家名，
 * `/domain unshare` 要能按名字撤销离线玩家的权限。
 *
 * 为什么不只用 usercache：{@code usercache.json} 的条目会过期（默认 1 个月），
 * 过期后就查不到名字了。这里在**授权那一刻**把 UUID→名字记下来，永久保留。
 *
 * 文件：config/better-biome-display/granted-names.json
 */
public final class DomainGrantNames {

    private DomainGrantNames() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** UUID 字符串 → 玩家名。 */
    private static final Map<String, String> uuidToName = new HashMap<>();
    private static boolean loaded = false;

    private static File file() {
        return new File(DomainServerConfig.configDir(), "granted-names.json");
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try {
            File f = file();
            if (!f.exists()) return;
            String json = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            Map<String, String> m = GSON.fromJson(json, new TypeToken<Map<String, String>>() {}.getType());
            if (m != null) {
                uuidToName.clear();
                uuidToName.putAll(m);
            }
        } catch (Exception e) {
            System.err.println("[BBD] 读取 granted-names.json 失败（忽略）：" + e.getMessage());
        }
    }

    private static void save() {
        try {
            DomainServerConfig.ensureDirs();
            String json = GSON.toJson(uuidToName);
            Files.write(file().toPath(), json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            System.err.println("[BBD] 保存 granted-names.json 失败：" + e.getMessage());
        }
    }

    /** 授权时调用：记住这个 UUID 对应的名字。 */
    public static void remember(UUID uuid, String name) {
        if (uuid == null || name == null || name.isEmpty()) return;
        load();
        String old = uuidToName.get(uuid.toString());
        if (name.equals(old)) return;
        uuidToName.put(uuid.toString(), name);
        save();
    }

    /** 按 UUID 查名字（查不到返回 null）。 */
    public static String nameOf(UUID uuid) {
        if (uuid == null) return null;
        load();
        return uuidToName.get(uuid.toString());
    }

    /** 按名字查 UUID（大小写不敏感；查不到返回 null）。 */
    public static UUID uuidOf(String name) {
        if (name == null || name.isEmpty()) return null;
        load();
        for (Map.Entry<String, String> e : uuidToName.entrySet()) {
            if (name.equalsIgnoreCase(e.getValue())) {
                try {
                    return UUID.fromString(e.getKey());
                } catch (Exception ignored) {
                    return null;
                }
            }
        }
        return null;
    }
}
