package com.example.darksoulsstylepatch.domain;

import com.example.darksoulsstylepatch.config.ModConfig;
import com.google.gson.Gson;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 领域数据。一个领域 = 一个名字 + 拥有者 + 维度 + 一组矩形形状 + 显示参数快照。
 * 显示参数是独立快照（创建时深拷贝自群系参数），与全局参数互不影响。
 */
public class Domain {
    /** 领域唯一 ID（用于标识和引用）。 */
    public UUID id;

    /** 领域名（玩家输入，可重复）。 */
    public String name;

    /** 创建者 UUID；自然生成领域为 null（系统/世界所有）。 */
    public UUID owner;

    /** 所属维度 ID（如 "minecraft:overworld"）。领域不跨维度。 */
    public String dimension;

    /** 形状（一组矩形）。 */
    public DomainBoxSet shape;

    /** 创建时间（epoch millis），用于自然领域重叠"后者优先"。 */
    public long createdAt;

    /**
     * 内容版本（epoch millis）：形状 / 名字 / 参数 / 权限变化时刷新。
     * 加锁、释放锁、保存但内容未变时**不**刷新（见 DomainService）。
     * 客户端用它判断本地清单里的那条是否过期。
     */
    public long updatedAt;

    /** 文字显示参数（深拷贝自群系参数快照）。 */
    public ModConfig.BiomeDisplayConfig textConfig;

    /** 背景参数（深拷贝自群系背景快照）。 */
    public ModConfig.BiomeBackgroundConfig backgroundConfig;

    /** 音效参数（深拷贝自群系音效快照）。 */
    public ModConfig.BiomeSoundConfig soundConfig;

    /** 被分享编辑权限的玩家 UUID 集合（仅创建者可授权；空/ null 表示无人被授权）。 */
    public Set<UUID> grantedPlayers;

    /** 正在编辑该领域（形状）的玩家 UUID；null = 无人编辑（并发编辑锁，规格十.7）。 */
    public UUID editingBy;

    public Domain() {
        this.id = UUID.randomUUID();
        this.shape = DomainBoxSet.empty();
        this.createdAt = System.currentTimeMillis();
        this.updatedAt = this.createdAt;
    }

    /** 是否为自然生成领域（无 owner）。 */
    public boolean isNatural() {
        return owner == null;
    }

    /** 返回此领域形状覆盖的所有区块 key（用于空间索引注册）。 */
    public Set<Long> getChunkKeys() {
        Set<Long> keys = new HashSet<>();
        for (DomainBox b : shape.getBoxes()) {
            int minCx = DomainChunkPos.blockToChunk(b.minX);
            int maxCx = DomainChunkPos.blockToChunk(b.maxX);
            int minCz = DomainChunkPos.blockToChunk(b.minZ);
            int maxCz = DomainChunkPos.blockToChunk(b.maxZ);
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    keys.add(DomainChunkPos.toLong(cx, cz));
                }
            }
        }
        return keys;
    }

    /** 深拷贝此领域（用于编辑前保存原状/撤销）。 */
    public Domain copy() {
        Domain d = new Domain();
        d.id = this.id;
        d.name = this.name;
        d.owner = this.owner;
        d.dimension = this.dimension;
        d.shape = this.shape;
        d.createdAt = this.createdAt;
        d.updatedAt = this.updatedAt;
        d.textConfig = this.textConfig == null ? null : ModConfig.copyBiomeConfig(this.textConfig);
        d.backgroundConfig = this.backgroundConfig == null ? null : ModConfig.copyBackgroundConfig(
                toBackgroundContainer(this.backgroundConfig)).biomeBackground;
        d.soundConfig = this.soundConfig == null ? null : ModConfig.copySoundConfig(
                toSoundContainer(this.soundConfig)).biomeSound;
        d.grantedPlayers = this.grantedPlayers == null ? null : new HashSet<>(this.grantedPlayers);
        d.editingBy = this.editingBy;
        return d;
    }

    /**
     * 内容是否与另一个领域相同（不含 updatedAt / editingBy / createdAt）。
     * 用于"保存了但什么都没改"时**不刷新** updatedAt，避免让所有客户端清单失效。
     */
    public boolean contentEquals(Domain other) {
        if (other == null) return false;
        return java.util.Objects.equals(name, other.name)
                && java.util.Objects.equals(dimension, other.dimension)
                && java.util.Objects.equals(shapeToJson(shape), shapeToJson(other.shape))
                && java.util.Objects.equals(GSON.toJson(textConfig), GSON.toJson(other.textConfig))
                && java.util.Objects.equals(GSON.toJson(backgroundConfig), GSON.toJson(other.backgroundConfig))
                && java.util.Objects.equals(GSON.toJson(soundConfig), GSON.toJson(other.soundConfig))
                // null 与空集合视为相同（避免把"没有授权"误判成内容变化）
                && java.util.Objects.equals(
                        grantedPlayers == null ? java.util.Set.of() : grantedPlayers,
                        other.grantedPlayers == null ? java.util.Set.of() : other.grantedPlayers);
    }

    private static ModConfig.BackgroundDisplayConfig toBackgroundContainer(ModConfig.BiomeBackgroundConfig bg) {
        ModConfig.BackgroundDisplayConfig c = new ModConfig.BackgroundDisplayConfig();
        c.biomeBackground = bg;
        return c;
    }

    private static ModConfig.SoundDisplayConfig toSoundContainer(ModConfig.BiomeSoundConfig snd) {
        ModConfig.SoundDisplayConfig c = new ModConfig.SoundDisplayConfig();
        c.biomeSound = snd;
        return c;
    }

    // ========== NBT 序列化 ==========
    private static final Gson GSON = new Gson();

    /** Codec 序列化（配置字段用 GSON 转 JSON 字符串存储）。 */
    public static final Codec<Domain> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.xmap(UUID::fromString, UUID::toString).fieldOf("id").forGetter(d -> d.id),
            Codec.STRING.optionalFieldOf("name", "").forGetter(d -> d.name == null ? "" : d.name),
            Codec.STRING.optionalFieldOf("owner", "")
                    .xmap(s -> s.isEmpty() ? null : UUID.fromString(s), o -> o == null ? "" : o.toString())
                    .forGetter(d -> d.owner),
            Codec.STRING.optionalFieldOf("dimension", "").forGetter(d -> d.dimension == null ? "" : d.dimension),
            DomainBoxSet.CODEC.fieldOf("shape").forGetter(d -> d.shape),
            Codec.LONG.optionalFieldOf("createdAt", 0L).forGetter(d -> d.createdAt),
            // 老存档没有 updatedAt → 读出来是 0，decode 里回退成 createdAt
            Codec.LONG.optionalFieldOf("updatedAt", 0L).forGetter(d -> d.updatedAt),
            Codec.STRING.optionalFieldOf("textConfig", "")
                    .forGetter(d -> d.textConfig == null ? "" : GSON.toJson(d.textConfig)),
            Codec.STRING.optionalFieldOf("backgroundConfig", "")
                    .forGetter(d -> d.backgroundConfig == null ? "" : GSON.toJson(d.backgroundConfig)),
            Codec.STRING.optionalFieldOf("soundConfig", "")
                    .forGetter(d -> d.soundConfig == null ? "" : GSON.toJson(d.soundConfig)),
            Codec.list(Codec.STRING).optionalFieldOf("grantedPlayers", java.util.Collections.emptyList())
                    .forGetter(d -> d.grantedPlayers == null ? java.util.Collections.emptyList()
                            : d.grantedPlayers.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList()))
    ).apply(instance, Domain::decode));

    /** 从 Codec 字段构造 Domain。 */
    private static Domain decode(UUID id, String name, UUID owner, String dimension,
                                 DomainBoxSet shape, long createdAt, long updatedAt,
                                 String textConfig, String backgroundConfig, String soundConfig,
                                 List<String> grantedPlayers) {
        Domain d = new Domain();
        d.id = id;
        d.name = name;
        d.owner = owner;
        d.dimension = dimension.isEmpty() ? null : dimension;
        d.shape = shape;
        d.createdAt = createdAt > 0 ? createdAt : System.currentTimeMillis();
        // 老存档没有该字段（0）→ 用 createdAt，保证所有领域都有可比较的版本
        d.updatedAt = updatedAt > 0 ? updatedAt : d.createdAt;
        if (!textConfig.isEmpty()) d.textConfig = GSON.fromJson(textConfig, ModConfig.BiomeDisplayConfig.class);
        if (!backgroundConfig.isEmpty()) d.backgroundConfig = GSON.fromJson(backgroundConfig, ModConfig.BiomeBackgroundConfig.class);
        if (!soundConfig.isEmpty()) d.soundConfig = GSON.fromJson(soundConfig, ModConfig.BiomeSoundConfig.class);
        if (grantedPlayers != null && !grantedPlayers.isEmpty()) {
            d.grantedPlayers = new HashSet<>();
            for (String s : grantedPlayers) {
                try { d.grantedPlayers.add(UUID.fromString(s)); } catch (Exception ignored) {}
            }
        }
        return d;
    }

    // ========== 网络传输序列化 ==========
    // 与本地 NBT/CODEC 使用完全一致的格式：textConfig/backgroundConfig/soundConfig
    // 都是 JSON 字符串，避免网络与本地编码不一致导致参数丢失。
    // 格式：{id,name,owner,dimension,shape,createdAt,textConfig,backgroundConfig,soundConfig}

    private static String shapeToJson(DomainBoxSet shape) {
        if (shape == null) return "";
        // 序列化为 boxes 列表：每个 box 的 minX,minY,minZ,maxX,maxY,maxZ
        StringBuilder sb = new StringBuilder("[");
        java.util.List<DomainBox> boxes = shape.getBoxes();
        for (int i = 0; i < boxes.size(); i++) {
            if (i > 0) sb.append(",");
            DomainBox b = boxes.get(i);
            sb.append("[").append(b.minX).append(",").append(b.minY).append(",").append(b.minZ)
              .append(",").append(b.maxX).append(",").append(b.maxY).append(",").append(b.maxZ).append("]");
        }
        sb.append("]");
        return sb.toString();
    }

    private static DomainBoxSet shapeFromJson(String s) {
        if (s == null || s.isEmpty()) return DomainBoxSet.empty();
        try {
            java.util.List<DomainBox> list = new java.util.ArrayList<>();
            int[][] arr = GSON.fromJson(s, int[][].class);
            if (arr != null) {
                for (int[] a : arr) {
                    if (a.length >= 6) {
                        list.add(new DomainBox(a[0], a[1], a[2], a[3], a[4], a[5]));
                    }
                }
            }
            return list.isEmpty() ? DomainBoxSet.empty() : new DomainBoxSet(list);
        } catch (Exception e) {
            return DomainBoxSet.empty();
        }
    }

    /** 序列化为网络 JSON（textConfig 等存字符串，与 CODEC 一致）。 */
    public String toNetworkJson() {
        return toNetworkJson(true);
    }

    /**
     * 序列化为网络 JSON。
     *
     * @param includeEditingBy 是否带上 editingBy（编辑锁持有者）。
     *                         全量同步时为 false —— 锁状态改由独立的锁状态包下发，
     *                         只发给对该领域有权限的玩家，避免无权限玩家收到。
     */
    public String toNetworkJson(boolean includeEditingBy) {
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"id\":\"").append(id == null ? "" : id.toString()).append("\"");
        sb.append(",\"name\":\"").append(name == null ? "" : escapeJson(name)).append("\"");
        sb.append(",\"owner\":\"").append(owner == null ? "" : owner.toString()).append("\"");
        sb.append(",\"dimension\":\"").append(dimension == null ? "" : escapeJson(dimension)).append("\"");
        sb.append(",\"shape\":").append(shapeToJson(shape));
        sb.append(",\"createdAt\":").append(createdAt);
        sb.append(",\"updatedAt\":").append(updatedAt);
        sb.append(",\"textConfig\":\"").append(textConfig == null ? "" : escapeJson(GSON.toJson(textConfig))).append("\"");
        sb.append(",\"backgroundConfig\":\"").append(backgroundConfig == null ? "" : escapeJson(GSON.toJson(backgroundConfig))).append("\"");
        sb.append(",\"soundConfig\":\"").append(soundConfig == null ? "" : escapeJson(GSON.toJson(soundConfig))).append("\"");
        sb.append(",\"grantedPlayers\":[");
        if (grantedPlayers != null) {
            int i = 0;
            for (UUID g : grantedPlayers) {
                if (i > 0) sb.append(",");
                sb.append("\"").append(g.toString()).append("\"");
                i++;
            }
        }
        sb.append("]");
        if (includeEditingBy) {
            sb.append(",\"editingBy\":\"").append(editingBy == null ? "" : editingBy.toString()).append("\"");
        }
        sb.append("}");
        return sb.toString();
    }

    /**
     * 序列化为"摘要" JSON：**不含三套渲染参数**（textConfig / backgroundConfig / soundConfig）。
     *
     * 用于清单按需推送的 withParams=false 场景。客户端解析后三套 config 为 null，
     * 合并时保留本地已有的参数（不会因为收到摘要而丢掉已下载的参数）。
     */
    public String toSummaryJson() {
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"id\":\"").append(id == null ? "" : id.toString()).append("\"");
        sb.append(",\"name\":\"").append(name == null ? "" : escapeJson(name)).append("\"");
        sb.append(",\"owner\":\"").append(owner == null ? "" : owner.toString()).append("\"");
        sb.append(",\"dimension\":\"").append(dimension == null ? "" : escapeJson(dimension)).append("\"");
        sb.append(",\"shape\":").append(shapeToJson(shape));
        sb.append(",\"createdAt\":").append(createdAt);
        sb.append(",\"updatedAt\":").append(updatedAt);
        sb.append(",\"grantedPlayers\":[");
        if (grantedPlayers != null) {
            int i = 0;
            for (UUID g : grantedPlayers) {
                if (i > 0) sb.append(",");
                sb.append("\"").append(g.toString()).append("\"");
                i++;
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    /** 从网络 JSON 解析 Domain。 */
    public static Domain fromNetworkJson(String json) {
        try {
            com.google.gson.JsonObject obj = GSON.fromJson(json, com.google.gson.JsonObject.class);
            if (obj == null) return null;
            Domain d = new Domain();
            String id = obj.has("id") ? obj.get("id").getAsString() : "";
            d.id = id.isEmpty() ? UUID.randomUUID() : UUID.fromString(id);
            d.name = obj.has("name") ? obj.get("name").getAsString() : "";
            String owner = obj.has("owner") ? obj.get("owner").getAsString() : "";
            d.owner = owner.isEmpty() ? null : UUID.fromString(owner);
            d.dimension = obj.has("dimension") ? obj.get("dimension").getAsString() : null;
            d.shape = shapeFromJson(obj.has("shape") ? obj.get("shape").toString() : "");
            d.createdAt = obj.has("createdAt") ? obj.get("createdAt").getAsLong() : System.currentTimeMillis();
            d.updatedAt = obj.has("updatedAt") ? obj.get("updatedAt").getAsLong() : d.createdAt;
            String tc = obj.has("textConfig") ? obj.get("textConfig").getAsString() : "";
            if (!tc.isEmpty()) d.textConfig = GSON.fromJson(tc, ModConfig.BiomeDisplayConfig.class);
            String bc = obj.has("backgroundConfig") ? obj.get("backgroundConfig").getAsString() : "";
            if (!bc.isEmpty()) d.backgroundConfig = GSON.fromJson(bc, ModConfig.BiomeBackgroundConfig.class);
            String sc = obj.has("soundConfig") ? obj.get("soundConfig").getAsString() : "";
            if (!sc.isEmpty()) d.soundConfig = GSON.fromJson(sc, ModConfig.BiomeSoundConfig.class);
            if (obj.has("grantedPlayers") && obj.get("grantedPlayers").isJsonArray()) {
                d.grantedPlayers = new java.util.HashSet<>();
                for (com.google.gson.JsonElement el : obj.getAsJsonArray("grantedPlayers")) {
                    try {
                        d.grantedPlayers.add(UUID.fromString(el.getAsString()));
                    } catch (Exception ignored) {
                    }
                }
            }
            if (obj.has("editingBy")) {
                String eb = obj.get("editingBy").getAsString();
                if (eb != null && !eb.isEmpty()) {
                    try { d.editingBy = UUID.fromString(eb); } catch (Exception ignored) {}
                }
            }
            return d;
        } catch (Exception e) {
            System.err.println("[BBD] fromNetworkJson 解析失败：" + e.getMessage());
            return null;
        }
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
