package com.example.darksoulsstylepatch.client.font;

import net.minecraft.util.Identifier;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.stb.STBTruetype;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * 动态字体数据（按需渲染字符）
 *
 * 所有布局度量均为基准单位，与清晰度无关。
 * 清晰度只影响光栅化纹理分辨率，不影响显示大小。
 * 支持独立轮廓图集，实现实时调整轮廓厚度。
 */
public class FontData {
    public static final float BASE_HEIGHT = 16.0f;
    public static final float CHARACTER_SPACING_MULTIPLIER = 1.13f;

    /**
     * 描边系数：直接指向 {@link com.example.darksoulsstylepatch.domain.util.StbTextCommon}，
     * 保证服务端贴图生成与客户端渲染用的是**同一个值**。
     */
    public static final float OUTLINE_THICKNESS_COEFFICIENT =
            com.example.darksoulsstylepatch.domain.util.StbTextCommon.OUTLINE_THICKNESS_COEFFICIENT;

    /**
     * STB 全局锁：LWJGL STB 库在多线程并发光栅化（服务端贴图生成 + 渲染线程字体绘制）时可能破坏堆，
     * 用同一把锁串行化所有 STB 调用，避免 jemalloc 堆损坏导致的随机 native 崩溃。
     * <p>
     * ⚠️ 这里**不是** new Object()，而是指向 {@link com.example.darksoulsstylepatch.domain.util.StbTextCommon#STB_LOCK}
     * 的**同一个对象**。写成两把锁会导致：服务端光栅化与客户端渲染同时进入 STB → 堆损坏 → 随机崩溃。
     */
    public static final Object STB_LOCK =
            com.example.darksoulsstylepatch.domain.util.StbTextCommon.STB_LOCK;

    public final String fontName;
    public final float baseAscent;
    public final float baseDescent;
    public final float baseLineGap;
    public final int resolution;
    public final float alignmentScale;
    public final int outlineThickness;

    private final ByteBuffer ttfBuffer;
    private final STBTTFontinfo fontInfo;
    private final float scale;

    private final GlyphAtlas atlas;

    private final Map<Character, FontChar> charMap = new HashMap<>();

    public FontData(String fontName, float baseAscent, float baseDescent, float baseLineGap, int resolution, float alignmentScale,
                    ByteBuffer ttfBuffer, STBTTFontinfo fontInfo, float scale, GlyphAtlas atlas) {
        this(fontName, baseAscent, baseDescent, baseLineGap, resolution, alignmentScale,
                ttfBuffer, fontInfo, scale, atlas, 0);
    }

    public FontData(String fontName, float baseAscent, float baseDescent, float baseLineGap, int resolution, float alignmentScale,
                    ByteBuffer ttfBuffer, STBTTFontinfo fontInfo, float scale, GlyphAtlas atlas, int outlineThickness) {
        this.fontName = fontName;
        this.baseAscent = baseAscent;
        this.baseDescent = baseDescent;
        this.baseLineGap = baseLineGap;
        this.resolution = resolution;
        this.alignmentScale = alignmentScale;
        this.ttfBuffer = ttfBuffer;
        this.fontInfo = fontInfo;
        this.scale = scale;
        this.atlas = atlas;
        this.outlineThickness = outlineThickness;
    }

    /**
     * 获取或创建字符（动态渲染，支持独立轮廓图集）
     */
    public FontChar getOrCreateGlyph(char c) {
        if (charMap.containsKey(c)) {
            return charMap.get(c);
        }

        if (c == ' ') {
            float baseAdvance = BASE_HEIGHT * 0.3f;
            FontChar space = new FontChar(' ', 0, 0, 0, 0, baseAdvance, 0, 0, 0, 0);
            charMap.put(' ', space);
            return space;
        }

        int codepoint = c;

        int[] advanceBuf = {0};
        int[] leftBearingBuf = {0};
        STBTruetype.stbtt_GetCodepointHMetrics(fontInfo, codepoint, advanceBuf, leftBearingBuf);
        int rasterAdvance = Math.round(advanceBuf[0] * scale);
        int rasterLeftBearing = Math.round(leftBearingBuf[0] * scale);

        int[] widthBuf = {0};
        int[] heightBuf = {0};
        int[] xoffBuf = {0};
        int[] yoffBuf = {0};
        byte[] pixels;
        int rasterWidth, rasterHeight, rasterXoff, rasterYoff;
        synchronized (STB_LOCK) {
            ByteBuffer bitmap = STBTruetype.stbtt_GetCodepointBitmap(
                    fontInfo, scale, scale, codepoint,
                    widthBuf, heightBuf, xoffBuf, yoffBuf);

            if (bitmap == null || widthBuf[0] == 0 || heightBuf[0] == 0) {
                return getDefaultChar();
            }

            rasterWidth = widthBuf[0];
            rasterHeight = heightBuf[0];
            rasterXoff = xoffBuf[0];
            rasterYoff = yoffBuf[0];

            pixels = new byte[rasterWidth * rasterHeight];
            for (int i = 0; i < rasterWidth * rasterHeight; i++) {
                pixels[i] = bitmap.get(i);
            }

            STBTruetype.stbtt_FreeBitmap(bitmap);
        }

        // [轮廓口径统一] 与服务端生成"领域名贴图"的公式保持一致：
        // 那边是 `outline * 0.15 * min(resolution, 8)`（清晰度上限 8 ✗），
        // 这里以前用**真实 clarity**（最高 20 ✗）→ 同样是 3 档轮廓，全局画出来比领域粗得多 ✔
        int outlineRadius = Math.round(outlineThickness * OUTLINE_THICKNESS_COEFFICIENT * Math.min(resolution, 8));

        int[] uv = atlas.addGlyph(rasterWidth, rasterHeight, pixels);
        if (uv == null) {
            return getDefaultChar();
        }

        float u = (float) uv[0];
        float v = (float) uv[1];

        float outlineU = 0, outlineV = 0;
        int outlineRasterWidth = 0, outlineRasterHeight = 0;
        float outlineBaseXOffset = 0, outlineBaseYOffset = 0;

        if (outlineRadius > 0) {
            int[] outlineResult = atlas.addOutlineGlyph(rasterWidth, rasterHeight, pixels, outlineRadius);
            if (outlineResult != null) {
                outlineU = (float) outlineResult[0];
                outlineV = (float) outlineResult[1];
                outlineRasterWidth = outlineResult[2];
                outlineRasterHeight = outlineResult[3];
                outlineBaseXOffset = (float) (rasterLeftBearing - outlineRadius) / resolution;
                outlineBaseYOffset = (float) (rasterYoff - outlineRadius) / resolution;
            }
        }

        float baseWidth = (float) rasterWidth / resolution;
        float baseHeight = (float) rasterHeight / resolution;
        float baseXOffset = (float) rasterLeftBearing / resolution;
        float baseYOffset = (float) rasterYoff / resolution;
        float baseAdvance = (float) rasterAdvance / resolution * CHARACTER_SPACING_MULTIPLIER;

        FontChar glyph = new FontChar(
                c,
                baseWidth, baseHeight,
                baseXOffset, baseYOffset, baseAdvance,
                rasterWidth, rasterHeight,
                u, v,
                outlineU, outlineV,
                outlineRasterWidth, outlineRasterHeight,
                outlineBaseXOffset, outlineBaseYOffset
        );

        charMap.put(c, glyph);
        return glyph;
    }

    public FontChar getChar(char c) {
        return getOrCreateGlyph(c);
    }

    private FontChar getDefaultChar() {
        float baseAdvance = BASE_HEIGHT * 0.5f;
        return new FontChar(' ', 8.0f, 8.0f, 0, 8.0f, baseAdvance, 8, 8, 0, 0);
    }

    public int getStringWidth(String text) {
        float width = 0;
        for (char c : text.toCharArray()) {
            width += getOrCreateGlyph(c).baseAdvance;
        }
        return Math.round(width);
    }

    public Identifier getAtlasTextureId() {
        return atlas.getTextureId();
    }

    public Identifier getOutlineAtlasTextureId() {
        return atlas.getOutlineTextureId();
    }

    public int getAtlasWidth() {
        return atlas.getWidth();
    }

    public int getAtlasHeight() {
        return atlas.getHeight();
    }

    public void close() {
        charMap.clear();
        atlas.close();
        // 关键：释放 STB native 内存，否则每次加载字体泄漏 ttfBuffer + fontInfo，
        // 反复切换字体/清晰度会导致 jemalloc 堆损坏 → 随机 native 崩溃
        synchronized (STB_LOCK) {
            if (fontInfo != null) {
                // [根治] 常驻的 STBTTFontinfo **绝不在这里释放**（它由字体缓存托管、跨 FontData 复用 ✗）
                if (FontLoader.isSharedFontInfo(fontInfo)) {
                    // 什么也不做：常驻对象交给字体缓存
                } else {
                try {
                    fontInfo.free();
                } catch (Exception e) {
                    System.err.println("[BBD] 释放字体结构失败：" + e.getMessage());
                }
                }
            }
            if (ttfBuffer != null) {
                // [根治 A] 由"字体缓冲缓存"托管的缓冲**不能在这里释放**（否则下次复用就是已释放内存 ✗）
                if (FontLoader.isSharedBuffer(ttfBuffer)) {
                    return;
                }
                try {
                    org.lwjgl.system.MemoryUtil.memFree(ttfBuffer);
                } catch (Exception e) {
                    System.err.println("[BBD] 释放字体缓冲失败：" + e.getMessage());
                }
            }
        }
    }
}

