package com.example.darksoulsstylepatch.domain.util;

import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.stb.STBTruetype;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * 纯 CPU 领域名贴图生成器（零 GL / 零 AWT / 零渲染线程依赖）。
 *
 * 原理：用 LWJGL 的 STBTruetype 直接把领域名按字体光栅化成灰度位图，
 * 拼成透明底白色字的 RGBA 像素数组，再用 STBImageWrite 编码成 PNG 字节。
 * 全程不创建 GL 纹理、不注册 texture、不碰 NativeImage/GlyphAtlas，
 * 因此可以在任意线程安全调用（服务端保存线程 / 客户端线程均可）。
 *
 * 任何一步失败都返回 null，调用方兜底回退默认字体，绝不会抛异常导致崩溃。
 * 注意：光栅化返回的 bitmap 必须 stbtt_FreeBitmap 释放，防止堆外内存泄漏。
 */
public final class DomainNameTexture {

    /** 贴图最大边长（规格四上限 2K）。 */
    public static final int MAX_DIMENSION = 2048;
    /** 渲染基准高度：mc textRenderer 高度 9px × resolution × 2，保证清晰度。 */
    private static final int BASE_FONT_HEIGHT = 9;
    /** 与 FontData.CHARACTER_SPACING_MULTIPLIER 一致的字间距系数（保持贴图与逐字渲染相同）。 */
    private static final float CHARACTER_SPACING_MULTIPLIER = 1.13f;
    /** 文字颜色：白色。 */
    private static final byte R = (byte) 255, G = (byte) 255, B = (byte) 255;

    private DomainNameTexture() {}

    /**
     * 渲染"领域名+字体"为 PNG 字节数组。
     *
     * @param text       要渲染的文字（领域名）
     * @param fontFile   字体文件（ttf/otf）
     * @param resolution 清晰度倍数（1-8，内部自动夹紧），影响光栅化分辨率
     * @return PNG 字节数组；任何失败返回 null（调用方兜底，不崩溃）
     */
    public static byte[] renderToPng(String text, File fontFile, int resolution) {
        return renderToPng(text, fontFile, resolution, 0);
    }

    /** 同上，带描边宽度（0-10；半径换算与客户端 FontData 完全一致）。 */
    public static byte[] renderToPng(String text, File fontFile, int resolution, int outlineWidth) {
        if (fontFile == null || !fontFile.exists()) return null;
        try (FileInputStream in = new FileInputStream(fontFile)) {
            return renderToPng(text, in.readAllBytes(), resolution, outlineWidth);
        } catch (Exception e) {
            System.err.println("[BBD] 读取字体文件失败：" + e.getMessage());
            return null;
        }
    }

    /**
     * 渲染"领域名+字体"为 PNG 字节数组（byte[] 重载，供服务端直接使用内存/存档中的字体数据，
     * 无需本机字体文件）。任何失败返回 null（调用方兜底，不崩溃）。
     */
    public static byte[] renderToPng(String text, byte[] fontData, int resolution) {
        return renderToPng(text, fontData, resolution, 0);
    }

    /**
     * 同上，带描边宽度：描边用**与客户端完全相同的那套膨胀算法**（GlyphAtlas.horizontalDilate/verticalDilate）
     * 直接烘进贴图 —— 环画在字形下层、黑色，字形照旧白色画在上面。
     * 描边宽度会进贴图身份（md5），所以改了描边保存后会重新生成，不会"认旧样子"。
     */
    public static byte[] renderToPng(String text, byte[] fontData, int resolution, int outlineWidth) {
        if (text == null || text.isEmpty()) return null;
        if (fontData == null || fontData.length == 0) return null;
        resolution = Math.max(1, Math.min(resolution, 8));
        // 描边半径：与客户端 FontData 同一公式（outline * OUTLINE_THICKNESS_COEFFICIENT * resolution）
        int outlineRadius = Math.round(Math.max(0, Math.min(outlineWidth, 10))
                * StbTextCommon.OUTLINE_THICKNESS_COEFFICIENT * resolution);

        // STB 全局锁：与渲染线程的字体光栅化（FontData.getOrCreateGlyph）串行，
        // 避免 LWJGL STB 库并发调用导致 jemalloc 堆损坏（随机 native 崩溃）
        // 注意：这里用的是 StbTextCommon.STB_LOCK —— 与客户端 FontData.STB_LOCK 是**同一个对象**
        synchronized (StbTextCommon.STB_LOCK) {
            ByteBuffer ttfBuffer = null;
            try {
                byte[] fileBytes = fontData;
                ttfBuffer = MemoryUtil.memAlloc(fileBytes.length);
                ttfBuffer.put(fileBytes).flip();

                int fontOffset = STBTruetype.stbtt_GetFontOffsetForIndex(ttfBuffer, 0);
                // ⚠️ 这里**绝对不能**调用 fontInfo.free()！
                // STBTTFontinfo.create() 内部用的是 ByteBuffer.allocateDirect（JVM 自己管理的内存），
                // 而 Struct.free() 走的是 MemoryUtil.nmemFree（LWJGL 原生分配器 / 装了 jemalloc.dll 时是 jemalloc）。
                // 用错分配器释放 = 堆元数据被写坏：
                //   - 客户端（有 jemalloc.dll）→ 立刻崩在 jemalloc.dll+0x317e0（历史上那批 native 崩溃就是它）
                //   - 专用服务器（无 jemalloc）→ 静默写坏系统堆，几十秒后 Windows 以 0xC0000374 强杀进程
                // 直接交给 GC 回收即可（结构体只有几十字节，且每张贴图只创建一次）。
                STBTTFontinfo fontInfo = STBTTFontinfo.create();
                if (!STBTruetype.stbtt_InitFont(fontInfo, ttfBuffer, fontOffset)) {
                    return null;
                }

                int targetHeightPx = BASE_FONT_HEIGHT * resolution * 2;
                float scale = STBTruetype.stbtt_ScaleForPixelHeight(fontInfo, targetHeightPx);

                // 若超 2K 上限则整体缩小光栅比例（像素级缩放，非图片缩放，保持清晰）
                for (int i = 0; i < 5; i++) {
                    Metrics m = measure(fontInfo, text, scale);
                    if (m.width <= MAX_DIMENSION && m.height <= MAX_DIMENSION) {
                        return rasterize(text, fontInfo, scale, m, outlineRadius);
                    }
                    scale *= 0.75f;
                }
                return null;
            } catch (Exception e) {
                System.err.println("[BBD] 领域名贴图生成失败：" + e.getMessage());
                e.printStackTrace();
                return null;
            } finally {
                if (ttfBuffer != null) MemoryUtil.memFree(ttfBuffer);
            }
        }
    }

    private static final class Metrics {
        int width, height, ascent, descent;
    }

    /**
     * 度量文本布局，与 FontData 完全一致：
     * - 每个字前进量 = rasterAdvance * CHARACTER_SPACING_MULTIPLIER(1.13)
     * - 无额外 spacing / padding，贴图紧密包围文字，避免纵向拉伸变形
     */
    private static Metrics measure(STBTTFontinfo info, String text, float scale) {
        Metrics m = new Metrics();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer a = stack.mallocInt(1), d = stack.mallocInt(1), g = stack.mallocInt(1);
            STBTruetype.stbtt_GetFontVMetrics(info, a, d, g);
            m.ascent = Math.round(a.get(0) * scale);
            m.descent = Math.round(-d.get(0) * scale);
        }
        int total = 0;
        for (char c : text.toCharArray()) {
            total += getSpacedAdvance(info, c, scale);
        }
        m.width = Math.max(1, total);
        m.height = Math.max(1, m.ascent + m.descent);
        return m;
    }

    /** 与 FontData 一致的前进量：rasterAdvance * 1.13（含字间距），缺失字形兜底。 */
    private static int getSpacedAdvance(STBTTFontinfo info, int codepoint, float scale) {
        int advance = getAdvance(info, codepoint, scale);
        return Math.round(advance * CHARACTER_SPACING_MULTIPLIER);
    }

    private static int getAdvance(STBTTFontinfo info, int codepoint, float scale) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer adv = stack.mallocInt(1), lsb = stack.mallocInt(1);
            STBTruetype.stbtt_GetCodepointHMetrics(info, codepoint, adv, lsb);
            int advance = Math.round(adv.get(0) * scale);
            // 缺失字形时 stb 可能返回 0 前进量，用基线间距兜底，避免字符重叠/被裁剪
            if (advance <= 0) {
                advance = Math.round(scale * 0.8f);
            }
            return advance;
        }
    }

    private static byte[] rasterize(String text, STBTTFontinfo info, float scale, Metrics m, int outlineRadius) {
        int width = m.width, height = m.height;
        int pixelCount = width * height;
        // 必须用 memCalloc（清零），memAlloc 不清零会导致背景出现垃圾像素
        ByteBuffer pixelBuf = MemoryUtil.memCalloc(pixelCount * 4); // RGBA
        try {

            int penX = 0;
            int baseY = m.ascent;

            for (char c : text.toCharArray()) {
                int advance = getSpacedAdvance(info, c, scale);
                boolean drawn = false;
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    IntBuffer w = stack.mallocInt(1), h = stack.mallocInt(1),
                            xo = stack.mallocInt(1), yo = stack.mallocInt(1);
                    ByteBuffer bitmap = STBTruetype.stbtt_GetCodepointBitmap(info, scale, scale, c, w, h, xo, yo);
                    if (bitmap != null) {
                        try {
                            int bw = w.get(0), bh = h.get(0), bx = xo.get(0), by = yo.get(0);
                            if (bw > 0 && bh > 0) {
                                // ===== 描边：复用客户端同一套膨胀（横向 + 纵向），只把"环"画成黑色 =====
                                // 与客户端 `GlyphAtlas.addOutlineGlyph` 的判定一致：环 = 核心之外、膨胀之内。
                                if (outlineRadius > 0) {
                                    byte[] mask = new byte[bw * bh];
                                    for (int i = 0; i < mask.length; i++) mask[i] = bitmap.get(i);
                                    int pad = outlineRadius;
                                    int pw = bw + pad * 2, ph = bh + pad * 2;
                                    byte[] padded = new byte[pw * ph];
                                    for (int y2 = 0; y2 < bh; y2++) {
                                        for (int x2 = 0; x2 < bw; x2++) {
                                            padded[(y2 + pad) * pw + (x2 + pad)] = mask[y2 * bw + x2];
                                        }
                                    }
                                    byte[] dil = StbTextCommon
                                            .verticalDilate(StbTextCommon
                                                    .horizontalDilate(padded, pw, ph, pad), pw, ph, pad);
                                    for (int y2 = 0; y2 < ph; y2++) {
                                        int ringY = baseY + by - pad + y2;
                                        if (ringY < 0 || ringY >= height) continue;
                                        for (int x2 = 0; x2 < pw; x2++) {
                                            if ((padded[y2 * pw + x2] & 0xFF)
                                                    >= StbTextCommon.THRESHOLD) {
                                                continue; // 字形核心：由后面的白色绘制覆盖
                                            }
                                            int a = dil[y2 * pw + x2] & 0xFF;
                                            if (a <= 0) continue;
                                            int ringX = penX + bx - pad + x2;
                                            if (ringX < 0 || ringX >= width) continue;
                                            int idx = (ringY * width + ringX) * 4;
                                            pixelBuf.put(idx, (byte) 0);
                                            pixelBuf.put(idx + 1, (byte) 0);
                                            pixelBuf.put(idx + 2, (byte) 0);
                                            pixelBuf.put(idx + 3, (byte) a);
                                        }
                                    }
                                }
                                for (int py = 0; py < bh; py++) {
                                    int dstY = baseY + by + py;
                                    if (dstY < 0 || dstY >= height) continue;
                                    for (int px = 0; px < bw; px++) {
                                        int dstX = penX + bx + px;
                                        if (dstX < 0 || dstX >= width) continue;
                                        int alpha = bitmap.get(py * bw + px) & 0xFF;
                                        if (alpha <= 0) continue;
                                        int idx = (dstY * width + dstX) * 4;
                                        pixelBuf.put(idx, R);
                                        pixelBuf.put(idx + 1, G);
                                        pixelBuf.put(idx + 2, B);
                                        pixelBuf.put(idx + 3, (byte) alpha);
                                    }
                                }
                                drawn = true;
                            }
                        } finally {
                            STBTruetype.stbtt_FreeBitmap(bitmap);
                        }
                    }
                }

                // 缺失字形（字体不含该字符）：绘制空心占位方块，保证名字完整显示不丢字
                if (!drawn) {
                    int boxW = Math.max(1, Math.round(advance * 0.7f));
                    int boxH = Math.max(1, m.ascent + m.descent);
                    int bx0 = penX;
                    int by0 = 0; // 贴图紧密包围文字（高度=ascent+descent），方块占满整个字高
                    for (int py = 0; py < boxH; py++) {
                        for (int px = 0; px < boxW; px++) {
                            boolean edge = px == 0 || py == 0 || px == boxW - 1 || py == boxH - 1;
                            if (!edge) continue;
                            int dstX = bx0 + px;
                            int dstY = by0 + py;
                            if (dstX < 0 || dstX >= width || dstY < 0 || dstY >= height) continue;
                            int idx = (dstY * width + dstX) * 4;
                            pixelBuf.put(idx, R);
                            pixelBuf.put(idx + 1, G);
                            pixelBuf.put(idx + 2, B);
                            pixelBuf.put(idx + 3, (byte) 255);
                        }
                    }
                }

                penX += advance;
            }

            // 关键：stbi_write_png_to_func 会检查 data.remaining() 是否足够 width*height*4，
            // 而我们的像素数据是通过绝对索引 put 写入的（position 始终为 0），
            // 若 flip() 会把 limit 设为 0 导致 remaining=0 抛异常。必须 clear() 重置为可读状态。
            pixelBuf.clear();
            return encodePng(pixelBuf, width, height);
        } finally {
            MemoryUtil.memFree(pixelBuf);
        }
    }

    private static byte[] encodePng(ByteBuffer rgba, int width, int height) {
        // 纯 Java PNG 编码（JDK Deflater + CRC32），零 native 依赖。
        // 之前用 STBImageWrite.stbi_write_png_to_func 反复出现 jemalloc 堆损坏崩溃，
        // 改用纯 Java 彻底杜绝 native 崩溃。
        try {
            // 扫描线：每行前加 filter byte 0（None），然后 RGBA 像素
            byte[] raw = new byte[width * height * 4 + height];
            int rawPos = 0;
            for (int y = 0; y < height; y++) {
                raw[rawPos++] = 0; // filter: None
                for (int x = 0; x < width; x++) {
                    int idx = (y * width + x) * 4;
                    raw[rawPos++] = rgba.get(idx);
                    raw[rawPos++] = rgba.get(idx + 1);
                    raw[rawPos++] = rgba.get(idx + 2);
                    raw[rawPos++] = rgba.get(idx + 3);
                }
            }

            // zlib 压缩（deflate + adler32 头）
            java.util.zip.Deflater deflater = new java.util.zip.Deflater(java.util.zip.Deflater.BEST_COMPRESSION);
            byte[] compressed;
            try {
                deflater.setInput(raw);
                deflater.finish();
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(raw.length / 2 + 64);
                byte[] buf = new byte[8192];
                while (!deflater.finished()) {
                    int n = deflater.deflate(buf);
                    if (n > 0) bos.write(buf, 0, n);
                }
                compressed = bos.toByteArray();
            } finally {
                deflater.end();
            }

            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(compressed.length + 128);
            // PNG 签名
            out.write(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
            // IHDR
            java.io.ByteArrayOutputStream ihdr = new java.io.ByteArrayOutputStream(13);
            writeIntBE(ihdr, width);
            writeIntBE(ihdr, height);
            ihdr.write(8);  // bit depth
            ihdr.write(6);  // color type RGBA
            ihdr.write(0);  // compression
            ihdr.write(0);  // filter
            ihdr.write(0);  // interlace
            writeChunk(out, "IHDR", ihdr.toByteArray());
            // IDAT
            writeChunk(out, "IDAT", compressed);
            // IEND
            writeChunk(out, "IEND", new byte[0]);
            return out.toByteArray();
        } catch (Exception e) {
            System.err.println("[BBD] PNG 编码失败：" + e.getMessage());
            return null;
        }
    }

    private static void writeIntBE(java.io.ByteArrayOutputStream bos, int v) {
        bos.write((v >>> 24) & 0xFF);
        bos.write((v >>> 16) & 0xFF);
        bos.write((v >>> 8) & 0xFF);
        bos.write(v & 0xFF);
    }

    private static void writeChunk(java.io.ByteArrayOutputStream out, String type, byte[] data) throws java.io.IOException {
        writeIntBE(out, data.length);
        byte[] typeBytes = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        out.write(typeBytes);
        out.write(data);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(typeBytes);
        crc.update(data);
        writeIntBE(out, (int) crc.getValue());
    }
}
