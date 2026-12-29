package com.example.darksoulsstylepatch.client.font;

import net.minecraft.client.MinecraftClient;
import net.minecraft.resource.Resource;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.stb.STBTruetype;
import org.lwjgl.system.MemoryUtil;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Optional;

public class FontLoader {
    /** [根治 A] 已缓存（共享）的字体字节缓冲：这些缓冲由缓存在管理，**FontData 不得释放**。 */
    private static final java.util.Map<ByteBuffer, Boolean> SHARED_BUFFERS =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    /** [根治 A] 字体文件 → 复用缓冲（key 含文件长度/修改时间，文件被替换时自动失效重读）。 */
    private static final java.util.Map<String, ByteBuffer> FONT_BUFFER_CACHE =
            java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    /**
     * [根治 A] 取"字体原始字节缓冲"（复用）：
     * 同一字体（同一路径+大小+修改时间）只读一次文件、只申请一块 native 内存，之后一直复用 ✔。
     * 这样"拖清晰度/描边"时**完全不产生 native 申请/释放** ✔。
     */
    public static ByteBuffer obtainBuffer(File fontFile) throws IOException {
        String key = fontFile.getAbsolutePath() + "|" + fontFile.length() + "|" + fontFile.lastModified();
        ByteBuffer cached = FONT_BUFFER_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        byte[] fileBytes = new FileInputStream(fontFile).readAllBytes();
        ByteBuffer buf = MemoryUtil.memAlloc(fileBytes.length);
        buf.put(fileBytes).flip();
        SHARED_BUFFERS.put(buf, Boolean.TRUE);
        FONT_BUFFER_CACHE.put(key, buf);
        return buf;
    }

    /** [根治 A] 该缓冲是否由缓存托管（FontData.close() 不得释放它）。 */
    public static boolean isSharedBuffer(ByteBuffer buf) {
        return buf != null && SHARED_BUFFERS.containsKey(buf);
    }

    /** [根治] 常驻的 STB 字体信息：字体缓冲 → STBTTFontinfo（只创建一次、永不释放）。 */
    private static final java.util.Map<ByteBuffer, STBTTFontinfo> SHARED_FONTINFOS =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    public static boolean isSharedFontInfo(STBTTFontinfo info) {
        return info != null && SHARED_FONTINFOS.containsValue(info);
    }

    /** [根治] 取（或首次创建）该字体缓冲对应的常驻 STBTTFontinfo。 */
    private static STBTTFontinfo fontInfoFor(ByteBuffer buf) throws IOException {
        STBTTFontinfo existing = SHARED_FONTINFOS.get(buf);
        if (existing != null) {
            return existing;
        }
        // 传入前把 position 复位到 0（STB 读的是"从 position 开始的剩余内容"，偏移错位会读越界）
        ByteBuffer probe = bufDuplicateFrom0(buf);
        int fontOffset = STBTruetype.stbtt_GetFontOffsetForIndex(probe, 0);
        STBTTFontinfo info = STBTTFontinfo.create();
        if (!STBTruetype.stbtt_InitFont(info, bufDuplicateFrom0(buf), fontOffset)) {
            info.free();
            throw new IOException("STB字体初始化失败");
        }
        SHARED_FONTINFOS.put(buf, info);
        return info;
    }

    /** 复位到 0 的副本（不改变原 buffer 的 position，避免影响其它调用）。 */
    private static ByteBuffer bufDuplicateFrom0(ByteBuffer buf) {
        ByteBuffer dup = buf.duplicate();
        dup.position(0);
        return dup;
    }



    public static FontData loadFont(File fontFile, int resolution) throws IOException {
        return loadFont(fontFile, resolution, 0);
    }

    public static FontData loadFont(File fontFile, int resolution, int outlineThickness) throws IOException {
        // [根治 A] 复用"字体原始字节缓冲"：换清晰度/描边时**不再读文件、不再 memAlloc/memFree 10MB native 块**。
        // （以前每拖一格都要重新申请+释放一块 ≈10MB 的 native 内存，是"堆被写坏"的高频动作之一。）
        ByteBuffer ttfBuffer = obtainBuffer(fontFile);
        return loadFontFromBuffer(ttfBuffer, fontFile.getName(), resolution, outlineThickness);
    }

    public static FontData loadFontFromResource(Identifier fontId, int resolution) throws IOException {
        return loadFontFromResource(fontId, resolution, 0);
    }

    public static FontData loadFontFromResource(Identifier fontId, int resolution, int outlineThickness) throws IOException {
        MinecraftClient mc = MinecraftClient.getInstance();
        ResourceManager resourceManager = mc.getResourceManager();
        
        Optional<Resource> resourceOpt = resourceManager.getResource(fontId);
        if (resourceOpt.isEmpty()) {
            throw new IOException("Font resource not found: " + fontId);
        }
        
        Resource resource = resourceOpt.get();
        byte[] fileBytes;
        try (InputStream is = resource.getInputStream()) {
            fileBytes = is.readAllBytes();
        }
        
        ByteBuffer ttfBuffer = MemoryUtil.memAlloc(fileBytes.length);
        ttfBuffer.put(fileBytes).flip();

        return loadFontFromBuffer(ttfBuffer, fontId.getPath(), resolution, outlineThickness);
    }

    private static FontData loadFontFromBuffer(ByteBuffer ttfBuffer, String name, int resolution, int outlineThickness) throws IOException {
        // STB 全局锁：避免 LWJGL STB 库并发调用导致 jemalloc 堆损坏
        synchronized (FontData.STB_LOCK) {
        // [根治] STB 字体信息常驻：缓冲被缓存托管后，`STBTTFontinfo` 也只创建一次、永不释放
        //（STB 内部持有"指向字体缓冲的裸指针"，反复创建/释放正是同类崩溃的常见来源；
        //  参考 LWJGL 论坛：the ttf buffer must be kept alive for as long as you're rendering）
        STBTTFontinfo fontInfo = fontInfoFor(ttfBuffer);

        try {
            int mcFontHeight = 9;
            try {
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc != null && mc.textRenderer != null) {
                    mcFontHeight = mc.textRenderer.fontHeight;
                }
            } catch (Exception e) {
            }

            float rasterHeight = (float) mcFontHeight * resolution;
            float scale = STBTruetype.stbtt_ScaleForPixelHeight(fontInfo, rasterHeight);

            int[] ascentBuf = {0};
            int[] descentBuf = {0};
            int[] lineGapBuf = {0};
            STBTruetype.stbtt_GetFontVMetrics(fontInfo, ascentBuf, descentBuf, lineGapBuf);
            
            int rasterAscent = Math.round(ascentBuf[0] * scale);
            int rasterDescent = Math.round(-descentBuf[0] * scale);
            int rasterLineGap = Math.round(lineGapBuf[0] * scale);

            float baseAscent = (float) rasterAscent / resolution;
            float baseDescent = (float) rasterDescent / resolution;
            float baseLineGap = (float) rasterLineGap / resolution;

            float alignmentScale = 0.89f;

            String fontName = name.replaceAll("\\.(ttf|otf|TTF|OTF)$", "");
            String safeName = Integer.toHexString(fontName.hashCode());
            Identifier textureId = Identifier.of("better-biome-display", "font_" + safeName + "_" + System.currentTimeMillis());
            // [回退"按字体共享画布"] 画布改为**按"字体_清晰度_描边"各自一块**：
            // 跨参数共享同一块画布时，"旧渲染器缓存的字形 UV"会被新内容覆盖 → 花屏/裂字/位移（实测出现 ✗）。
            // 真正消掉崩溃的是"字体字节缓冲 + STBTTFontinfo 常驻"（上面两处 ✔），画布不必共享 ✔。
            // 同一参数再次使用时会从画布池复用（那时旧渲染器已死、布局一致、覆盖干净 ✔）。
            // 先**不使用画布池**：池在"淘汰"时可能销毁一块"仍被活着的渲染器使用"的画布 → 花屏 ✗。
            // 消除崩溃靠的是"字体字节缓冲 + STBTTFontinfo 常驻"（上面 ✔）；等确认稳定后再上"带所有权"的画布池。
            GlyphAtlas atlas = new GlyphAtlas(textureId);

            return new FontData(
                    fontName, baseAscent, baseDescent, baseLineGap, resolution, alignmentScale,
                    ttfBuffer, fontInfo, scale, atlas, outlineThickness
            );
        } catch (Exception e) {
            if (!isSharedBuffer(ttfBuffer)) { // 共享缓冲不能释放
                MemoryUtil.memFree(ttfBuffer);
            }
            if (!isSharedFontInfo(fontInfo)) { // 常驻 STBTTFontinfo 不能释放
                fontInfo.free();
            }
            throw e;
        }
        } // synchronized(STB_LOCK)
    }
}