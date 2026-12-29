package com.example.darksoulsstylepatch.domain.server;

import com.example.darksoulsstylepatch.domain.network.DomainPayloads;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.WorldSavePath;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;

/**
 * 领域资源服务端存储。
 *
 * 服务器把玩家上传的资源文件按内容哈希（MD5）去重存储到存档目录：
 *   <存档>/better-biome-display/
 *     ├─ fonts/       (哈希.otf/ttf)
 *     ├─ backgrounds/ (哈希.png)
 *     └─ sounds/      (哈希.ogg)
 *
 * 文件名用"原始名__哈希.ext"，这样既能按名字查找（领域引用存的是逻辑名），
 * 又能按哈希去重（内容相同只存一份）。
 */
public final class DomainResourceStore {

    private DomainResourceStore() {}

    /** 服务器存档内领域资源根目录。 */
    public static File getResourceRoot(ServerWorld world) {
        File saveDir = world.getServer().getSavePath(WorldSavePath.ROOT).toFile();
        return new File(saveDir, "better-biome-display");
    }

    private static File getTypeDir(ServerWorld world, DomainPayloads.ResourceType type) {
        // FONT_TEXTURE 贴图与字体共用 fonts 目录（贴图由 syncFontTextures 生成并存于此）
        if (type == DomainPayloads.ResourceType.FONT_TEXTURE) {
            return new File(getResourceRoot(world), "fonts");
        }
        return new File(getResourceRoot(world), type.name().toLowerCase());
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

    /**
     * 玩家上传字体文件的存储目录（服务端按哈希去重存于此，
     * 服务端生成"领域名+字体"贴图时从此目录读取字体）。与贴图 fonts/ 目录分离，
     * 避免 syncFontTextures 的"无引用贴图清理"误删字体。
     */
    public static File getUploadedFontsDir(ServerWorld world) {
        return new File(getResourceRoot(world), "font");
    }

    /**
     * 清洗网络传入的文件逻辑名，防止路径穿越（去 / \ .. 等危险字符）。
     * 正常文件名（中文字体名/背景名/音效名）均保留。
     */
    public static String sanitizeName(String name) {
        if (name == null) return "";
        String s = name.replace('\\', '_').replace('/', '_');
        s = s.replace("..", "_");
        s = s.replace("\u0000", "_");
        return s;
    }

    /**
     * 分块上传合法性校验：块数 ≤ MAX_UPLOAD_CHUNKS（单文件 ≤20MB），索引合法。
     * 防止恶意客户端用超大 totalChunks 触发 OOM 崩服；超出即"无法识别"（不存、不识别）。
     */
    public static boolean isValidChunkParams(int chunkIndex, int totalChunks) {
        if (totalChunks <= 0 || totalChunks > DomainPayloads.MAX_UPLOAD_CHUNKS) return false;
        if (chunkIndex < 0 || chunkIndex >= totalChunks) return false;
        return true;
    }

    /** 按哈希去重保存资源文件（无归属信息，旧调用）。返回实际文件名（含哈希后缀）。 */
    public static String save(ServerWorld world, DomainPayloads.ResourceType type, String name, byte[] content) throws IOException {
        return save(world, type, name, content, null);
    }

    /**
     * 按哈希去重保存资源文件（同名共存）。
     * 只删除**同一上传者**名下的同名旧文件；别人的同名文件保持不动（这就是"不再互相顶掉"的关键）。
     */
    public static String save(ServerWorld world, DomainPayloads.ResourceType type, String name, byte[] content,
                              java.util.UUID owner) throws IOException {
        File dir = getTypeDir(world, type);
        if (!dir.exists()) Files.createDirectories(dir.toPath());

        String safeName = sanitizeName(name);
        if (safeName.isEmpty()) return null;

        String hash = md5(content);
        String extension = getExtension(type);
        String storedName = safeName + "__" + hash + extension;

        File target = new File(dir, storedName);
        if (!target.exists()) {
            Files.write(target.toPath(), content);
        }
        // 同一逻辑名只保留"同一上传者"的最新一份；别人的同名文件不动
        File[] oldFiles = dir.listFiles();
        if (oldFiles != null) {
            for (File f : oldFiles) {
                if (!f.isFile() || f.getName().equals(storedName)) continue;
                if (!logicalNameOf(f.getName()).equals(safeName)) continue;
                java.util.UUID otherOwner = DomainUploadRegistry.ownerOfFile(
                        world, type, safeName, hashOfStoredName(f.getName()));
                if (otherOwner != null && !otherOwner.equals(owner)) continue; // 别人的文件：不碰
                try {
                    Files.deleteIfExists(f.toPath());
                } catch (IOException ignored) {
                }
            }
        }
        return storedName;
    }

    /** 存储文件名 → 内容哈希（只认结尾 32 位十六进制；没有则返回空串）。 */
    public static String hashOfStoredName(String fileName) {
        if (fileName == null) return "";
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        int sep = base.lastIndexOf("__");
        if (sep <= 0 || sep + 2 + 32 != base.length()) return "";
        String h = base.substring(sep + 2);
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return "";
        }
        return h;
    }

    /** 按 (类型, 逻辑名, 哈希) 定位存储文件（同名共存：不同上传者各一份）。找不到返回 null。 */
    public static File storedFileOf(ServerWorld world, DomainPayloads.ResourceType type, String name, String hash) {
        if (world == null || name == null || name.isEmpty() || hash == null || hash.isEmpty()) return null;
        File f = new File(getTypeDir(world, type), sanitizeName(name) + "__" + hash + getExtension(type));
        return f.isFile() ? f : null;
    }

    // ========== 分块上传拼装缓存（带内存上限，防"发半截文件"把服务端内存吃爆） ==========
    /** 单块最大字节数（与协议分块一致）。 */
    private static final int CHUNK_BYTES = 65536;
    /** 未完成上传的空闲超时（毫秒）：超过即丢弃。 */
    private static final long PENDING_IDLE_MS = 60_000L;
    /** 单个玩家最多同时有几个未完成上传（正常保存一次最多 1~2 个，留足余量）。 */
    private static final int MAX_PENDING_PER_PLAYER = 8;
    /** 单个玩家未完成缓冲的总字节上限（正常上传几乎瞬时完成，碰不到）。 */
    private static final long MAX_PENDING_BYTES_PER_PLAYER = 48L * 1024 * 1024;
    /** 全局未完成缓冲键数上限（防大量玩家 × 海量名字一起占内存）。 */
    private static final int MAX_PENDING_KEYS = 128;

    /** 一次未完成的上传：边收边长（按实际收到的数据占内存，不再一次预分配 20MB）。 */
    private static final class PendingUpload {
        final java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
        final java.util.UUID owner;
        long lastTouchedMs;
        PendingUpload(java.util.UUID owner, long now) {
            this.owner = owner;
            this.lastTouchedMs = now;
        }
    }

    /** key = type.name() + "/" + name。仅服务端线程访问。 */
    private static final java.util.Map<String, PendingUpload> CHUNK_UPLOAD_BUFFER = new java.util.HashMap<>();

    /** 最近一次上传被拒的原因（服务端线程；供调用方回执使用）。 */
    private static String lastUploadReject = null;

    /** 最近一次上传成功后，被配额淘汰的旧文件列表（服务端线程；供调用方通知客户端清上传指纹）。 */
    private static java.util.List<DomainUploadRegistry.EvictedInfo> lastEvicted = new java.util.ArrayList<>();

    /** 取走并清空"最近一次上传被拒原因"（无则返回 null）。 */
    public static String takeLastUploadReject() {
        String r = lastUploadReject;
        lastUploadReject = null;
        return r;
    }

    /** 取走并清空"最近一次上传被淘汰的旧文件信息"（无则返回空列表）。 */
    public static java.util.List<DomainUploadRegistry.EvictedInfo> takeLastEvicted() {
        java.util.List<DomainUploadRegistry.EvictedInfo> r = lastEvicted;
        lastEvicted = new java.util.ArrayList<>();
        return r;
    }

    /** 丢弃超时未完成的上传缓冲（收到新块时顺带清理，不用开线程）。 */
    private static void sweepIdleUploads(long now) {
        java.util.Iterator<java.util.Map.Entry<String, PendingUpload>> it = CHUNK_UPLOAD_BUFFER.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<String, PendingUpload> e = it.next();
            if (now - e.getValue().lastTouchedMs > PENDING_IDLE_MS) {
                it.remove();
                System.out.println("[BBD] 未完成上传超时已丢弃：" + e.getKey());
            }
        }
    }

    /** 是否允许为（新）上传开一个缓冲：按玩家 / 全局双重设闸。 */
    private static boolean allowNewPending(String key, java.util.UUID owner) {
        int mine = 0;
        long myBytes = 0L;
        for (java.util.Map.Entry<String, PendingUpload> e : CHUNK_UPLOAD_BUFFER.entrySet()) {
            if (e.getKey().equals(key)) continue; // 同一逻辑名的重传算替换，不计新增
            if (owner != null && owner.equals(e.getValue().owner)) {
                mine++;
                myBytes += e.getValue().data.size();
            }
        }
        if (owner != null && (mine >= MAX_PENDING_PER_PLAYER || myBytes >= MAX_PENDING_BYTES_PER_PLAYER)) {
            System.out.println("[BBD] 该玩家未完成上传过多，已丢弃新上传：" + key + " player=" + owner);
            return false;
        }
        if (!CHUNK_UPLOAD_BUFFER.containsKey(key) && CHUNK_UPLOAD_BUFFER.size() >= MAX_PENDING_KEYS) {
            System.out.println("[BBD] 服务器未完成上传缓冲已满，已丢弃新上传：" + key);
            return false;
        }
        return true;
    }

    /**
     * 分块保存资源文件（服务端）。
     * 要求块**按序**到达（正常客户端就按序发；重传从第 0 块重新开始）。
     * 最后一块到达时先做类型/配额校验，再写盘并登记上传者。
     * @return true=最后一块且已成功写入；false=尚未完成，或被拒绝/参数非法（原因见 takeLastUploadReject）
     */
    public static boolean saveChunk(ServerWorld world, DomainPayloads.ResourceType type, String name,
                                    int chunkIndex, int totalChunks, byte[] chunk, java.util.UUID owner) throws IOException {
        lastUploadReject = null;
        lastEvicted = new java.util.ArrayList<>();
        // 安全白名单：客户端只允许上传 FONT / BACKGROUND / SOUND 三类资源。
        // FONT_TEXTURE（字体贴图）只能由服务端自绘生成，客户端一律拒绝（防绕过配额 / 贴图掉包）。
        if (type == null || (type != DomainPayloads.ResourceType.FONT
                && type != DomainPayloads.ResourceType.BACKGROUND
                && type != DomainPayloads.ResourceType.SOUND)) {
            lastUploadReject = "rejected";
            if (chunkIndex == 0) {
                System.out.println("[BBD] 拒绝客户端上传非资源类型：type=" + type + " name=" + name
                        + " player=" + owner);
            }
            return false;
        }
        // 安全校验：拒绝非法分块参数（防 OOM 崩服）和路径穿越名（防任意文件写入）
        if (!isValidChunkParams(chunkIndex, totalChunks)) return false;
        // 块长度校验：协议块 ≤64KB（防越界写入 / 畸形输入）
        if (chunk == null || chunk.length <= 0 || chunk.length > CHUNK_BYTES) return false;
        name = sanitizeName(name);
        if (name.isEmpty()) return false;

        long now = System.currentTimeMillis();
        sweepIdleUploads(now);

        String key = type.name() + "/" + name;
        PendingUpload pending = CHUNK_UPLOAD_BUFFER.get(key);
        if (chunkIndex == 0) {
            // 第 0 块 = 一次全新上传（重传也从头开始）→ 直接重置这个键
            if (!allowNewPending(key, owner)) return false;
            pending = new PendingUpload(owner, now);
            CHUNK_UPLOAD_BUFFER.put(key, pending);
        } else if (pending == null || pending.data.size() != chunkIndex * CHUNK_BYTES) {
            // 缺块 / 乱序 / 中间块超长 → 丢弃（不做"凭空补零"，避免存进去一个坏文件）
            return false;
        }
        pending.data.write(chunk, 0, chunk.length);
        pending.lastTouchedMs = now;
        if (chunkIndex != totalChunks - 1) return false;

        CHUNK_UPLOAD_BUFFER.remove(key);
        byte[] full = pending.data.toByteArray();
        int totalLen = full.length;

        // 类型校验：图片必须 ≤10MB 且像素数 ≤4096×4096（客户端已拦一道，这里再拦一道防绕过）
        if (type == DomainPayloads.ResourceType.BACKGROUND
                && !com.example.darksoulsstylepatch.config.ResourceValidator.isImageUsableBytes(full)) {
            lastUploadReject = "invalid";
            System.out.println("[BBD] 上传图片不符合规格（大小/像素），已拒绝：name=" + name
                    + " size=" + totalLen + " player=" + owner);
            return false;
        }

        // 配额计划：先算出要淘汰哪些旧文件（不删）；拒绝则一个都不删
        DomainUploadRegistry.QuotaPlan plan = DomainUploadRegistry.planUpload(world, owner, type, name, totalLen);
        if (!plan.allowed) {
            lastUploadReject = "quota";
            System.out.println("[BBD] 上传被配额拒绝：type=" + type + " name=" + name
                    + " size=" + totalLen + " player=" + owner);
            return false;
        }
        String storedName = save(world, type, name, full, owner);
        if (storedName == null) {
            lastUploadReject = "error";
            return false;
        }
        // 登记 (类型, 逻辑名, 内容哈希) → 上传者：同名共存时靠它区分"这份是谁的"
        DomainUploadRegistry.put(world, type, name, hashOfStoredName(storedName), owner);
        // 先写后删：新文件写入成功后再删计划的旧文件
        for (File old : plan.evictFiles) {
            String oldLogical = logicalNameOf(old.getName());
            String oldHash = hashOfStoredName(old.getName());
            long oldSize = old.length();
            try {
                if (Files.deleteIfExists(old.toPath())) {
                    DomainUploadRegistry.forget(world, type, oldLogical, oldHash);
                    if (!oldLogical.isEmpty()) {
                        lastEvicted.add(new DomainUploadRegistry.EvictedInfo(type, oldLogical));
                    }
                    System.out.println("[BBD] 配额淘汰旧上传文件：type=" + type + " name=" + oldLogical
                            + " size=" + oldSize + " player=" + owner);
                }
            } catch (Exception e) {
                System.err.println("[BBD] 配额淘汰旧上传文件失败：" + old.getName() + " -> " + e.getMessage());
            }
        }
        System.out.println("[BBD] 服务器保存资源完成：type=" + type + " name=" + name + " size=" + totalLen
                + " player=" + owner);
        return true;
    }

    /** 列出某类型目录下的所有普通文件（目录不存在返回空数组）。 */
    public static File[] listTypeFiles(ServerWorld world, DomainPayloads.ResourceType type) {
        File dir = getTypeDir(world, type);
        File[] files = dir.listFiles();
        if (files == null) return new File[0];
        java.util.List<File> out = new java.util.ArrayList<>();
        for (File f : files) {
            if (f.isFile()) out.add(f);
        }
        return out.toArray(new File[0]);
    }

    /** 读取资源文件内容（不分块，全量返回）。兼容"名字__哈希.ext"与"名字.ext"两种存储格式。 */
    public static byte[] read(ServerWorld world, DomainPayloads.ResourceType type, String name) throws IOException {
        return read(world, type, name, "");
    }

    /**
     * 读取资源文件内容（同名共存）。
     * owner 非空 → 只取该上传者的那一份（别人的同名文件绝不下发）；
     * owner 为空 → 旧行为：按名字取最新的一份。
     */
    public static byte[] read(ServerWorld world, DomainPayloads.ResourceType type, String name, String owner) throws IOException {
        File dir = getTypeDir(world, type);
        if (!dir.exists()) return null;
        name = sanitizeName(name);
        if (name.isEmpty()) return null;

        // 字体贴图只认服务端自绘的 <32 位十六进制名字>.png：
        // 不接受任何 "<名字>__<哈希>.png" 上传存储格式，也不按上传者区分，防止上传文件顶替/掉包贴图。
        if (type == DomainPayloads.ResourceType.FONT_TEXTURE) {
            if (name.length() != 32) return null;
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
                if (!hex) return null;
            }
            File exact = new File(dir, name + ".png");
            return exact.isFile() ? Files.readAllBytes(exact.toPath()) : null;
        }

        if (owner != null && !owner.isEmpty()) {
            String hash = DomainUploadRegistry.hashOf(world, type, name, owner);
            File exact = storedFileOf(world, type, name, hash);
            if (exact != null) return Files.readAllBytes(exact.toPath());
            return null; // 该上传者名下没有这个文件 → 明确"没有"（不退回别人的同名文件）
        }

        File[] files = dir.listFiles();
        File best = null;
        if (files != null) {
            for (File f : files) {
                // 精确匹配逻辑名（不能按 "名字__" 前缀匹配：逻辑名本身可能含 "__"，
                // 例如同时存在 "X" 与 "X__Y" 时，请求 X 会错误命中 X__Y）
                if (logicalNameOf(f.getName()).equals(name)) {
                    // 同逻辑名可能存在多个历史哈希文件，返回最新的一份
                    if (best == null || f.lastModified() > best.lastModified()) best = f;
                }
            }
        }
        return best != null ? Files.readAllBytes(best.toPath()) : null;
    }

    /** 分块读取资源文件内容。若文件不存在返回 null。 */
    public static byte[][] readChunks(ServerWorld world, DomainPayloads.ResourceType type, String name, int chunkSize) throws IOException {
        return readChunks(world, type, name, chunkSize, "");
    }

    /**
     * 分块读取并按内容哈希校验（expectedHash 非空且与实际内容不符 → 返回 null，拒绝下发）。
     * 用于"本地来源"的引用：服务器上同逻辑名的文件可能是别的玩家上传的，哈希不符就不下发，避免同名串号。
     */
    public static byte[][] readChunks(ServerWorld world, DomainPayloads.ResourceType type, String name,
                                      int chunkSize, String expectedHash) throws IOException {
        return readChunks(world, type, name, chunkSize, expectedHash, "");
    }

    /** 分块读取并按内容哈希校验，同时按 (名字+上传者) 精确定位（同名共存）。 */
    public static byte[][] readChunks(ServerWorld world, DomainPayloads.ResourceType type, String name,
                                      int chunkSize, String expectedHash, String owner) throws IOException {
        byte[] full = read(world, type, name, owner);
        if (full == null) return null;
        if (expectedHash != null && !expectedHash.isEmpty() && !expectedHash.equalsIgnoreCase(md5(full))) {
            System.out.println("[BBD] 服务器同名文件内容与引用哈希不符，拒绝下发：" + type.name() + "/" + name);
            return null;
        }
        return splitChunks(full, chunkSize);
    }

    /** 把完整内容切成 ≤chunkSize 的分块（最后一块可短）。 */
    private static byte[][] splitChunks(byte[] full, int chunkSize) {
        int totalChunks = (full.length + chunkSize - 1) / chunkSize;
        if (totalChunks <= 0) totalChunks = 1;
        byte[][] chunks = new byte[totalChunks][];
        for (int i = 0; i < totalChunks; i++) {
            int start = i * chunkSize;
            int len = Math.min(chunkSize, full.length - start);
            chunks[i] = java.util.Arrays.copyOfRange(full, start, start + len);
        }
        return chunks;
    }

    /** 分块读取任意文件内容（资源库 server_lib 文件下发用）。文件不存在/非法返回 null。 */
    public static byte[][] readChunksFromFile(File file, int chunkSize) {
        if (file == null || !file.isFile() || !file.exists() || chunkSize <= 0) return null;
        try {
            byte[] full = Files.readAllBytes(file.toPath());
            return splitChunks(full, chunkSize);
        } catch (Exception e) {
            System.err.println("[BBD] 读取资源库文件失败：" + file.getName() + " -> " + e.getMessage());
            return null;
        }
    }

    /** 判断服务器是否已有该逻辑名的资源。 */
    public static boolean exists(ServerWorld world, DomainPayloads.ResourceType type, String name) {
        File dir = getTypeDir(world, type);
        if (!dir.exists()) return false;
        name = sanitizeName(name);
        if (name.isEmpty()) return false;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                // 精确匹配逻辑名（理由同 read()：逻辑名可能含 "__"）
                if (logicalNameOf(f.getName()).equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 从存储文件名提取逻辑名。存储文件名 = 逻辑名 + "__" + md5 + ".ext"，
     * 但玩家起的逻辑名本身可能含 "__"（如 "4.危！_绿幕与黑幕__Av1..."），
     * 故不能 split("__")[0] 截断——从扩展名前【最后一个】"__" 处切分最稳。
     */
    public static String logicalNameOf(String fileName) {
        if (fileName == null) return "";
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        int sep = base.lastIndexOf("__");
        return sep > 0 ? base.substring(0, sep) : base;
    }

    /**
     * 删除服务器上所有玩家上传的自定义文件（字体/背景/音效，不含服务端生成的贴图 fonts/）。
     * 开启限制模式时调用（规格：直接清除旧的玩家上传文件）。
     * 返回删除的文件数。
     */
    public static int clearAllPlayerUploads(ServerWorld world) {
        int deleted = 0;
        DomainPayloads.ResourceType[] types = {
                DomainPayloads.ResourceType.FONT,
                DomainPayloads.ResourceType.BACKGROUND,
                DomainPayloads.ResourceType.SOUND
        };
        for (DomainPayloads.ResourceType type : types) {
            File dir = getTypeDir(world, type);
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (f.isFile()) {
                    try {
                        Files.deleteIfExists(f.toPath());
                        deleted++;
                    } catch (IOException e) {
                        System.err.println("[BBD] 清除玩家上传文件失败：" + f.getName() + " -> " + e.getMessage());
                    }
                }
            }
        }
        // 连带清除"由玩家上传字体光栅化生成的贴图"（fonts/*.png）：
        // 否则字体文件虽然删了，别人仍能下载到这些贴图，等于旧上传字体的效果还在。
        File fontsDir = new File(getResourceRoot(world), "fonts");
        File[] textures = fontsDir.listFiles();
        if (textures != null) {
            for (File f : textures) {
                if (f.isFile() && f.getName().endsWith(".png")) {
                    try {
                        Files.deleteIfExists(f.toPath());
                        deleted++;
                    } catch (IOException e) {
                        System.err.println("[BBD] 清除字体贴图失败：" + f.getName() + " -> " + e.getMessage());
                    }
                }
            }
        }
        // 文件已清空 → 上传者登记（配额账本）一并清空
        try {
            DomainUploadRegistry.clearAll(world);
        } catch (Exception ignored) {
        }
        return deleted;
    }

    /**
     * 清理 fonts/ 目录里带 "__" 的残留 PNG（旧版本可能被伪造上传的 "<名字>__<哈希>.png"）。
     * 服务端自绘字体贴图恒为 "<32位md5>.png"（不含 "__"），删掉这些残留不会影响正常贴图。
     */
    public static int cleanupStrayFontTextures(ServerWorld world) {
        File fontsDir = new File(getResourceRoot(world), "fonts");
        if (!fontsDir.isDirectory()) return 0;
        File[] files = fontsDir.listFiles();
        if (files == null) return 0;
        int deleted = 0;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName();
            if (!n.endsWith(".png") || !n.contains("__")) continue;
            try {
                if (Files.deleteIfExists(f.toPath())) deleted++;
            } catch (IOException ignored) {
            }
        }
        return deleted;
    }

    /** 清理存档目录中不再被引用的资源文件。referenced 为逻辑名集合。 */
    public static void cleanup(ServerWorld world, DomainPayloads.ResourceType type, java.util.Set<String> referenced) {
        File dir = getTypeDir(world, type);
        if (!dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                String logicalName = logicalNameOf(f.getName());
                if (!referenced.contains(logicalName)) {
                    try {
                        Files.deleteIfExists(f.toPath());
                    } catch (IOException e) {
                        System.err.println("[BBD] 清理服务器领域资源失败：" + f.getName());
                    }
                }
            }
        }
    }

    private static String md5(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest(data)) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(data.hashCode());
        }
    }
}
