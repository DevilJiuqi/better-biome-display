package com.example.darksoulsstylepatch.client.font;

/**
 * 单个字符数据（GPU图集版本），供 common 模块共享。
 * 
 * 两套度量体系：
 * - 光栅化单位（raster*）：字符在纹理中的实际像素大小，用于纹理采样
 * - 基准单位（base*）：归一化后的布局单位，与清晰度无关，用于排版计算
 *
 * 支持独立轮廓图集，实现实时调整轮廓厚度
 */
public class FontChar {
    public final char character;

    // 基准单位（用于布局，与清晰度无关）
    public final float baseWidth;
    public final float baseHeight;
    public final float baseXOffset;
    public final float baseYOffset;
    public final float baseAdvance;

    // 光栅化大小（用于纹理采样）
    public final int rasterWidth;
    public final int rasterHeight;

    // 纹理坐标
    public final float u;
    public final float v;

    // 轮廓相关（独立轮廓图集）
    public final float outlineU;
    public final float outlineV;
    public final int outlineRasterWidth;
    public final int outlineRasterHeight;
    public final float outlineBaseXOffset;
    public final float outlineBaseYOffset;

    public FontChar(char character,
                    float baseWidth, float baseHeight,
                    float baseXOffset, float baseYOffset, float baseAdvance,
                    int rasterWidth, int rasterHeight,
                    float u, float v) {
        this(character, baseWidth, baseHeight,
                baseXOffset, baseYOffset, baseAdvance,
                rasterWidth, rasterHeight, u, v,
                0, 0, 0, 0, 0, 0);
    }

    public FontChar(char character,
                    float baseWidth, float baseHeight,
                    float baseXOffset, float baseYOffset, float baseAdvance,
                    int rasterWidth, int rasterHeight,
                    float u, float v,
                    float outlineU, float outlineV,
                    int outlineRasterWidth, int outlineRasterHeight,
                    float outlineBaseXOffset, float outlineBaseYOffset) {
        this.character = character;
        this.baseWidth = baseWidth;
        this.baseHeight = baseHeight;
        this.baseXOffset = baseXOffset;
        this.baseYOffset = baseYOffset;
        this.baseAdvance = baseAdvance;
        this.rasterWidth = rasterWidth;
        this.rasterHeight = rasterHeight;
        this.u = u;
        this.v = v;
        this.outlineU = outlineU;
        this.outlineV = outlineV;
        this.outlineRasterWidth = outlineRasterWidth;
        this.outlineRasterHeight = outlineRasterHeight;
        this.outlineBaseXOffset = outlineBaseXOffset;
        this.outlineBaseYOffset = outlineBaseYOffset;
    }
}
