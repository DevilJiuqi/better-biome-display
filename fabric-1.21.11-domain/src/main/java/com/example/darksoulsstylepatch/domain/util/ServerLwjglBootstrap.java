package com.example.darksoulsstylepatch.domain.util;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 专用服务器端"自带 LWJGL"的启动器（纯服务端适配用，客户端完全不会走到这里）。
 *
 * <p>背景：领域名贴图的光栅化依赖 LWJGL 的 STB（stb_truetype 的 native 绑定），
 * 而原版专用服务器不带 LWJGL，所以以前在专用服务器上"安排了生成但永远画不出来"，
 * 错误还被 tick 里的 catch 吞掉，日志里只剩文件夹永远是 0 个文件。</p>
 *
 * <p>做法：构建时把 LWJGL 的 jar 和 natives 作为**普通文件**塞进本 mod jar 的
 * {@code bbd-libs/} 目录（不作为 mod 依赖，Fabric 不会加载它）。专用服务器开服时：</p>
 * <ol>
 *   <li>校验/解压到 {@code <服务端根目录>/better-biome-display/libs/lwjgl-3.3.3/}（持久保存，缺了自动补）；</li>
 *   <li>用一个**独立的类加载器**（父加载器 = JDK 平台加载器）加载它们，
 *       这样它看不到 Minecraft 自带的 LWJGL，也不会与之混用 —— 从根上避免当年"两份 native 打架"的崩溃；</li>
 *   <li>自检：真的调用一次 native（memAlloc/memFree + 加载 STB 绑定），确认这支笔能写字；</li>
 *   <li>自检通过后，反射调用隔离加载器里的 {@code DomainNameTexture.renderToPng}。</li>
 * </ol>
 *
 * <p>失败处理：分"可恢复 / 不可恢复"两类。可恢复的（写权限、被杀软锁、解压不完整）
 * 会在每次绘制请求时按冷却重试；不可恢复的（平台不匹配，例如 Linux 服务器只带了 Windows natives）
 * 只报一次明确的错误并说明怎么补，之后不再重试。任何情况下都不会让服务端崩。</p>
 */
public final class ServerLwjglBootstrap {

    /** 打包进 jar 的 LWJGL 版本（必须与客户端 Minecraft 自带版本一致，保证画出来逐像素相同）。 */
    public static final String LWJGL_VERSION = "3.3.3";

    /** jar 内资源目录：普通文件，不是 mod 依赖。 */
    private static final String RES_DIR = "/bbd-libs/";

    private static final String[] LIB_JARS = {
            "lwjgl-" + LWJGL_VERSION + ".jar",
            "lwjgl-stb-" + LWJGL_VERSION + ".jar",
    };

    private static final String[] NATIVE_JARS = {
            "lwjgl-" + LWJGL_VERSION + "-natives-windows.jar",
            "lwjgl-stb-" + LWJGL_VERSION + "-natives-windows.jar",
    };

    /** 光栅化源码单独打的小包（含 DomainNameTexture + StbTextCommon，零 mod 依赖）。 */
    private static final String RASTERIZER_JAR = "bbd-rasterizer.jar";

    private static final String RASTERIZER_CLASS =
            "com.example.darksoulsstylepatch.domain.util.DomainNameTexture";

    /** 可恢复失败后的重试冷却（毫秒）。 */
    private static final long RETRY_COOLDOWN_MS = 30_000L;

    /** 玩家提示节流（毫秒）：同一玩家 5 分钟最多一句，避免刷屏。 */
    private static final long NOTICE_COOLDOWN_MS = 300_000L;

    private static volatile boolean ready;
    private static volatile boolean unrecoverable;
    private static volatile long lastAttemptAt;
    private static volatile String lastFailure = "";
    private static volatile String libsDirText = "";
    private static volatile URLClassLoader loader;
    private static volatile Method renderMethod;

    private static final Map<UUID, Long> NOTICED = new ConcurrentHashMap<>();

    private ServerLwjglBootstrap() {
    }

    // ==================== 对外接口 ====================

    /** 当前是否是"专用服务器"（客户端/集成服务端都是 false，走 Minecraft 自带的 LWJGL）。 */
    public static boolean isDedicatedServer() {
        try {
            return FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 专用服务器是否已经就绪（自检通过）。 */
    public static boolean isReady() {
        return ready;
    }

    /** 是否处于"不可恢复失败"（平台不匹配等）；此时不再重试。 */
    public static boolean isUnrecoverable() {
        return unrecoverable;
    }

    /**
     * 专用服务器启动时调用（世界加载之前）：解压 → 建隔离加载器 → 自检。
     * 客户端不要调用。
     */
    public static synchronized void initializeAtServerStart() {
        if (ready || unrecoverable) return;
        initOnce(true);
    }

    /**
     * 把一个领域名渲染成 PNG（服务端专用）。任何失败都返回 null，绝不抛异常。
     * 可恢复的失败会按 30 秒冷却自动重试初始化。
     */
    public static byte[] renderPng(String text, File fontFile, int resolution, int outlineWidth) {
        if (text == null || text.isEmpty() || fontFile == null || !fontFile.isFile()) return null;
        if (!ensureReady()) return null;
        Method m = renderMethod;
        if (m == null) return null;
        try {
            return (byte[]) m.invoke(null, text, fontFile, resolution, outlineWidth);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause() == null ? ite : ite.getCause();
            System.err.println("[BBD] 服务端绘制领域名贴图失败：" + cause);
            return null;
        } catch (Throwable t) {
            System.err.println("[BBD] 服务端绘制领域名贴图失败：" + t);
            return null;
        }
    }

    /** 画不出贴图时给玩家一句提示（节流，避免刷屏）；服务端正常时不说话。 */
    public static void notifyPlayerIfBroken(ServerPlayerEntity player) {
        if (player == null || ready) return;
        if (!unrecoverable && !failed()) return;
        UUID id = player.getUuid();
        long now = System.currentTimeMillis();
        Long last = NOTICED.get(id);
        if (last != null && now - last < NOTICE_COOLDOWN_MS) return;
        NOTICED.put(id, now);
        try {
            player.sendMessage(Text.literal("服务端无法绘制领域名贴图，详见服务端日志"), false);
        } catch (Throwable ignored) {
        }
    }

    // ==================== 内部实现 ====================

    private static boolean failed() {
        return !ready && !lastFailure.isEmpty();
    }

    private static synchronized boolean ensureReady() {
        if (ready) return true;
        if (unrecoverable) return false;
        long now = System.currentTimeMillis();
        if (now - lastAttemptAt < RETRY_COOLDOWN_MS) return false;
        initOnce(false);
        return ready;
    }

    private static void initOnce(boolean atStartup) {
        lastAttemptAt = System.currentTimeMillis();
        try {
            // ① 平台检查：jar 内只打包了 windows-x64 的 natives
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
            boolean windowsX64 = os.contains("win") && ("amd64".equals(arch) || "x86_64".equals(arch));
            if (!windowsX64) {
                unrecoverable = true;
                fail("当前平台是 " + os + "/" + arch + "，但本 jar 只打包了 windows-x64 的 natives。",
                        "如果在别的系统开服：把 org.lwjgl:lwjgl 和 org.lwjgl:lwjgl-stb 对应平台的 natives jar"
                                + "（例如 natives-linux / natives-macos）加入 build.gradle 的 bbdLibs 打包清单后重新构建。");
                return;
            }

            // ② 解压/校验（持久目录，不走系统临时目录；缺了会自动补回来）
            Path libsDir = FabricLoader.getInstance().getGameDir()
                    .resolve("better-biome-display")
                    .resolve("libs")
                    .resolve("lwjgl-" + LWJGL_VERSION);
            Path nativesDir = libsDir.resolve("natives");
            Files.createDirectories(nativesDir);
            libsDirText = libsDir.toAbsolutePath().toString();

            for (String name : LIB_JARS) {
                ensureEmbeddedFile(name, libsDir.resolve(name));
            }
            for (String name : NATIVE_JARS) {
                Path jar = libsDir.resolve(name);
                ensureEmbeddedFile(name, jar);
                extractNatives(jar, nativesDir);
            }
            ensureEmbeddedFile(RASTERIZER_JAR, libsDir.resolve(RASTERIZER_JAR));

            // ③ 告诉 LWJGL 去哪里找 DLL（必须在任何 LWJGL 类被加载之前设置）
            System.setProperty("org.lwjgl.librarypath", nativesDir.toAbsolutePath().toString());

            // ④ 独立类加载器：父加载器用 JDK 平台加载器，故意看不见 Minecraft / mod 的类
            List<URL> urls = new ArrayList<>();
            for (String name : LIB_JARS) {
                urls.add(libsDir.resolve(name).toUri().toURL());
            }
            urls.add(libsDir.resolve(RASTERIZER_JAR).toUri().toURL());
            URLClassLoader cl = new URLClassLoader(urls.toArray(new URL[0]), ClassLoader.getPlatformClassLoader());

            // ⑤ 自检：真的调一次 native（分配/释放内存），再加载 STB 绑定（触发 lwjgl_stb.dll 加载）
            Class<?> memoryUtil = Class.forName("org.lwjgl.system.MemoryUtil", true, cl);
            Method memAlloc = memoryUtil.getMethod("memAlloc", int.class);
            Method memFree = memoryUtil.getMethod("memFree", java.nio.Buffer.class);
            Object buffer = memAlloc.invoke(null, 64);
            memFree.invoke(null, buffer);
            Class.forName("org.lwjgl.stb.STBTruetype", true, cl);

            // ⑥ 取出绘制入口
            Class<?> rasterizer = Class.forName(RASTERIZER_CLASS, true, cl);
            Method render = rasterizer.getMethod("renderToPng", String.class, File.class, int.class, int.class);

            loader = cl;
            renderMethod = render;
            lastFailure = "";
            ready = true;
            System.out.println("[BBD] 服务端自带 LWJGL 已就绪：lwjgl " + LWJGL_VERSION
                    + " / natives=windows-x64 / 目录=" + libsDirText);
        } catch (Throwable t) {
            String msg = String.valueOf(t);
            boolean ioProblem = t instanceof IOException || msg.contains("拒绝访问") || msg.contains("Access is denied")
                    || msg.contains("used by another process") || msg.contains("另一个程序正在使用");
            boolean platformProblem = (t instanceof UnsatisfiedLinkError)
                    && (msg.contains("32-bit") || msg.contains("64-bit") || msg.contains("Can't load"));
            if (platformProblem) {
                unrecoverable = true;
                fail("DLL 与当前 Java 架构不匹配：" + msg,
                        "确认开服用的是 64 位 Java 21（本 jar 只带 windows-x64 的 natives）。");
            } else if (ioProblem) {
                fail("解压/校验失败：" + msg,
                        "检查 " + (libsDirText.isEmpty() ? "<服务端目录>/better-biome-display/libs" : libsDirText)
                                + " 是否可写、是否被杀毒软件锁定；本类会在下次绘制请求时自动重试。");
            } else {
                fail(msg,
                        "如果反复出现，请把这段日志完整发给作者；本类会在下次绘制请求时自动重试。");
            }
        }
    }

    private static void fail(String reason, String suggestion) {
        lastFailure = reason;
        String os = System.getProperty("os.name", "?") + "/" + System.getProperty("os.arch", "?");
        System.err.println("[BBD] ===== 服务端自带 LWJGL 初始化失败 =====");
        System.err.println("[BBD] 原因: " + reason);
        System.err.println("[BBD] 平台: " + os + " / Java " + System.getProperty("java.version", "?"));
        System.err.println("[BBD] 目录: " + (libsDirText.isEmpty() ? "(尚未创建)" : libsDirText));
        System.err.println("[BBD] 影响: 专用服务器无法绘制领域名贴图，其余功能（领域物品/清单/背景/音效）正常。");
        System.err.println("[BBD] 处理: " + suggestion);
        System.err.println("[BBD] 重试: " + (unrecoverable ? "不会重试（该错误重试也没用）" : "每次绘制请求时按 30 秒冷却重试"));
        System.err.println("[BBD] =====================================");
    }

    /** 把 jar 内的 bbd-libs 文件复制到磁盘；已存在且大小一致就跳过。 */
    private static void ensureEmbeddedFile(String resName, Path target) throws IOException {
        byte[] data = readEmbedded(resName);
        if (Files.isRegularFile(target) && Files.size(target) == data.length) return;
        Files.copy(new ByteArrayInputStream(data), target, StandardCopyOption.REPLACE_EXISTING);
    }

    /** 读取 jar 内的 bbd-libs 文件：先走 classloader 资源，取不到再走 mod 容器路径。 */
    private static byte[] readEmbedded(String resName) throws IOException {
        InputStream in = ServerLwjglBootstrap.class.getResourceAsStream(RES_DIR + resName);
        if (in != null) {
            try {
                return readAll(in);
            } finally {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
        // 兜底：部分加载器对 classloader 资源路径处理不同，直接用 mod 容器定位
        try {
            java.util.Optional<Path> p = FabricLoader.getInstance()
                    .getModContainer("better-biome-display-domain")
                    .flatMap(c -> c.findPath("bbd-libs/" + resName));
            if (p.isPresent()) return Files.readAllBytes(p.get());
        } catch (Throwable ignored) {
        }
        throw new IOException("jar 内缺少 bbd-libs/" + resName + "（构建时没打包进来）");
    }

    /** 从 natives jar 里抽出 DLL，平铺到 natives 目录（LWJGL 按 org.lwjgl.librarypath 找）。 */
    private static void extractNatives(Path nativesJar, Path nativesDir) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(nativesJar))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory() || !name.toLowerCase(Locale.ROOT).endsWith(".dll")) continue;
                if (name.contains("META-INF/")) continue;
                String fileName = name.substring(name.lastIndexOf('/') + 1);
                Path target = nativesDir.resolve(fileName);
                long expected = entry.getSize();
                if (Files.isRegularFile(target) && (expected <= 0 || Files.size(target) == expected)) continue;
                Files.copy(zis, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
