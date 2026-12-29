package com.example.darksoulsstylepatch.client.font;

import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.resources.ResourceLocation;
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
    /** [防崩溃] 已缓存（共享）的字体字节缓冲：这些缓冲由缓存在管理，**FontData 不得释放**。 */
    private static final java.util.Map<ByteBuffer, Boolean> SHARED_BUFFERS =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    /** [防崩溃] 字体文件 → 复用缓冲（key 含文件长度/修改时间，文件被替换时自动失效重读）。 */
    private static final java.util.Map<String, ByteBuffer> FONT_BUFFER_CACHE =
            java.util.Collections.synchronizedMap(new java.util.HashMap<>());
    /** [防崩溃] 常驻的 STB 字体信息：字体缓冲 → STBTTFontinfo（只创建一次、永不释放）。 */
    private static final java.util.Map<ByteBuffer, STBTTFontinfo> SHARED_FONTINFOS =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    /** [防崩溃] 取"字体原始字节缓冲"（复用）：同一字体只读一次文件、只申请一块 native 内存 ✔。 */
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

    /** [防崩溃] 该缓冲是否由缓存托管（FontData.close() 不得释放它）。 */
    public static boolean isSharedBuffer(ByteBuffer buf) {
        return buf != null && SHARED_BUFFERS.containsKey(buf);
    }

    public static boolean isSharedFontInfo(STBTTFontinfo info) {
        return info != null && SHARED_FONTINFOS.containsValue(info);
    }

    /** [防崩溃] 取（或首次创建）该字体缓冲对应的常驻 STBTTFontinfo（STB 内部持有缓冲裸指针，必须保活 ✗）。 */
    private static STBTTFontinfo fontInfoFor(ByteBuffer buf) throws IOException {
        STBTTFontinfo existing = SHARED_FONTINFOS.get(buf);
        if (existing != null) {
            return existing;
        }
        int fontOffset = STBTruetype.stbtt_GetFontOffsetForIndex(bufDuplicateFrom0(buf), 0);
        STBTTFontinfo info = STBTTFontinfo.create();
        if (!STBTruetype.stbtt_InitFont(info, bufDuplicateFrom0(buf), fontOffset)) {
            info.free();
            throw new IOException("STB字体初始化失败");
        }
        SHARED_FONTINFOS.put(buf, info);
        return info;
    }

    /** 复位到 0 的副本（不改变原 buffer 的 position）。 */
    private static ByteBuffer bufDuplicateFrom0(ByteBuffer buf) {
        ByteBuffer dup = buf.duplicate();
        dup.position(0);
        return dup;
    }

    public static FontData loadFont(File fontFile, int resolution) throws IOException {
        return loadFont(fontFile, resolution, 0);
    }

    public static FontData loadFont(File fontFile, int resolution, int outlineThickness) throws IOException {
        // [防崩溃] 复用字体字节缓冲：换清晰度/描边时不再读盘、不再 memAlloc/memFree
        ByteBuffer ttfBuffer = obtainBuffer(fontFile);
        return loadFontFromBuffer(ttfBuffer, fontFile.getName(), resolution, outlineThickness);
    }

    public static FontData loadFontFromResource(ResourceLocation fontId, int resolution) throws IOException {
        return loadFontFromResource(fontId, resolution, 0);
    }

    public static FontData loadFontFromResource(ResourceLocation fontId, int resolution, int outlineThickness) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        ResourceManager resourceManager = mc.getResourceManager();
        
        Optional<Resource> resourceOpt = resourceManager.getResource(fontId);
        if (resourceOpt.isEmpty()) {
            throw new IOException("Font resource not found: " + fontId);
        }
        
        Resource resource = resourceOpt.get();
        byte[] fileBytes;
        try (InputStream is = resource.open()) {
            fileBytes = is.readAllBytes();
        }
        
        ByteBuffer ttfBuffer = MemoryUtil.memAlloc(fileBytes.length);
        ttfBuffer.put(fileBytes).flip();

        return loadFontFromBuffer(ttfBuffer, fontId.getPath(), resolution, outlineThickness);
    }

    private static FontData loadFontFromBuffer(ByteBuffer ttfBuffer, String name, int resolution, int outlineThickness) throws IOException {
        // [防崩溃] 常驻 STBTTFontinfo（只创建一次、永不释放 ✗）；position 复位避免偏移错位
        STBTTFontinfo fontInfo = fontInfoFor(ttfBuffer);

        try {
            int mcFontHeight = 9;
            try {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.font != null) {
                    mcFontHeight = mc.font.lineHeight;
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
            ResourceLocation textureId = ResourceLocation.fromNamespaceAndPath("better-biome-display", "font_" + safeName + "_" + System.currentTimeMillis());
            GlyphAtlas atlas = new GlyphAtlas(textureId);

            return new FontData(
                    fontName, baseAscent, baseDescent, baseLineGap, resolution, alignmentScale,
                    ttfBuffer, fontInfo, scale, atlas, outlineThickness
            );
        } catch (Exception e) {
            if (!isSharedBuffer(ttfBuffer)) {
                MemoryUtil.memFree(ttfBuffer);
            }
            if (!isSharedFontInfo(fontInfo)) {
                fontInfo.free();
            }
            throw e;
        }
    }
}