package com.example.darksoulsstylepatch.client.font;

import net.minecraft.resources.ResourceLocation;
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
    public static final float OUTLINE_THICKNESS_COEFFICIENT = 0.15f;
    public static final float CHARACTER_SPACING_MULTIPLIER = 1.13f;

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
        ByteBuffer bitmap = STBTruetype.stbtt_GetCodepointBitmap(
                fontInfo, scale, scale, codepoint,
                widthBuf, heightBuf, xoffBuf, yoffBuf);

        if (bitmap == null || widthBuf[0] == 0 || heightBuf[0] == 0) {
            return getDefaultChar();
        }

        int rasterWidth = widthBuf[0];
        int rasterHeight = heightBuf[0];
        int rasterXoff = xoffBuf[0];
        int rasterYoff = yoffBuf[0];

        byte[] pixels = new byte[rasterWidth * rasterHeight];
        for (int i = 0; i < rasterWidth * rasterHeight; i++) {
            pixels[i] = bitmap.get(i);
        }

        STBTruetype.stbtt_FreeBitmap(bitmap);

        // [轮廓口径统一] 与服务端生成"领域名贴图"的公式一致：`outline × 0.15 × min(resolution, 8)`
        // （以前用真实清晰度、最高 20 → 全局轮廓比领域粗得多）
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

    public ResourceLocation getAtlasTextureId() {
        return atlas.getTextureId();
    }

    public ResourceLocation getOutlineAtlasTextureId() {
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
    }
}

