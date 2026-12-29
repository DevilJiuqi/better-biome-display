package com.example.darksoulsstylepatch.client.font;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;

public class FontRenderer {
    private final FontData fontData;

    public FontRenderer(FontData fontData) {
        this.fontData = fontData;
    }

    public void drawString(DrawContext context, String text, float x, float y, int color, float extraScale) {
        if (text.isEmpty() || fontData.getAtlasTextureId() == null) return;

        context.getMatrices().push();
        context.getMatrices().translate(x, y, 0);

        float totalScale = 1.0f / fontData.resolution * fontData.alignmentScale * extraScale;
        context.getMatrices().scale(totalScale, totalScale, 1);

        float baseY = fontData.baseAscent * fontData.resolution;
        float currentX = 0.0f;

        for (char c : text.toCharArray()) {
            FontChar ch = fontData.getOrCreateGlyph(c);

            if (ch == null || ch.rasterWidth == 0 || ch.rasterHeight == 0) {
                currentX += ch != null ? ch.baseAdvance * fontData.resolution : 8;
                continue;
            }

            float drawX = currentX + ch.baseXOffset * fontData.resolution;
            float drawY = baseY + ch.baseYOffset * fontData.resolution;

            drawTexturedQuad(context, fontData.getAtlasTextureId(),
                    drawX, drawY, ch.rasterWidth, ch.rasterHeight,
                    ch.u, ch.v, fontData.getAtlasWidth(), fontData.getAtlasHeight(),
                    color);

            currentX += ch.baseAdvance * fontData.resolution;
        }

        context.getMatrices().pop();
    }

    public void drawStringWithOutline(DrawContext context, String text, float x, float y, int textColor, int outlineColor, float extraScale) {
        if (text.isEmpty() || fontData.getAtlasTextureId() == null) return;

        Identifier outlineTextureId = fontData.getOutlineAtlasTextureId();
        if (outlineTextureId == null) {
            drawString(context, text, x, y, textColor, extraScale);
            return;
        }

        context.getMatrices().push();
        context.getMatrices().translate(x, y, 0);

        float totalScale = 1.0f / fontData.resolution * fontData.alignmentScale * extraScale;
        context.getMatrices().scale(totalScale, totalScale, 1);

        float baseY = fontData.baseAscent * fontData.resolution;
        float currentX = 0.0f;
        int atlasW = fontData.getAtlasWidth();
        int atlasH = fontData.getAtlasHeight();

        // Draw outline first
        for (char c : text.toCharArray()) {
            FontChar ch = fontData.getOrCreateGlyph(c);

            if (ch == null || ch.outlineRasterWidth == 0 || ch.outlineRasterHeight == 0) {
                currentX += ch != null ? ch.baseAdvance * fontData.resolution : 8;
                continue;
            }

            float drawX = currentX + ch.outlineBaseXOffset * fontData.resolution;
            float drawY = baseY + ch.outlineBaseYOffset * fontData.resolution;

            drawTexturedQuad(context, outlineTextureId,
                    drawX, drawY, ch.outlineRasterWidth, ch.outlineRasterHeight,
                    ch.outlineU, ch.outlineV, atlasW, atlasH,
                    outlineColor);

            currentX += ch.baseAdvance * fontData.resolution;
        }

        // Draw main text
        currentX = 0.0f;

        for (char c : text.toCharArray()) {
            FontChar ch = fontData.getOrCreateGlyph(c);

            if (ch == null || ch.rasterWidth == 0 || ch.rasterHeight == 0) {
                currentX += ch != null ? ch.baseAdvance * fontData.resolution : 8;
                continue;
            }

            float drawX = currentX + ch.baseXOffset * fontData.resolution;
            float drawY = baseY + ch.baseYOffset * fontData.resolution;

            drawTexturedQuad(context, fontData.getAtlasTextureId(),
                    drawX, drawY, ch.rasterWidth, ch.rasterHeight,
                    ch.u, ch.v, atlasW, atlasH,
                    textColor);

            currentX += ch.baseAdvance * fontData.resolution;
        }

        context.getMatrices().pop();
    }

    /**
     * 绘制带纹理和颜色的四边形
     * 使用 RenderSystem.setShaderColor 控制全局颜色（包含 alpha），
     * 顶点颜色使用白色不透明，确保颜色/透明度正确传递
     */
    private void drawTexturedQuad(DrawContext context, Identifier textureId,
                                  float x, float y, int width, int height,
                                  float u, float v, int texW, int texH,
                                  int color) {
        int a = (color >> 24) & 0xFF;
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8)  & 0xFF;
        int b =  color        & 0xFF;

        float alphaF = a / 255.0f;
        float redF = r / 255.0f;
        float greenF = g / 255.0f;
        float blueF = b / 255.0f;

        // 使用 setShaderColor 控制全局颜色（这是关键修复）
        RenderSystem.setShaderColor(redF, greenF, blueF, alphaF);

        // UV坐标归一化（0-1范围）
        float u0 = u / (float) texW;
        float v0 = v / (float) texH;
        float u1 = (u + width) / (float) texW;
        float v1 = (v + height) / (float) texH;

        int x1i = (int) x;
        int x2i = (int) (x + width);
        int y1i = (int) y;
        int y2i = (int) (y + height);

        // DrawContext 原生方法：QUADS模式 + 纹理 + 顶点颜色（白色，实际颜色由setShaderColor控制）
        context.drawTexturedQuad(textureId,
                x1i, x2i, y1i, y2i,
                0,
                u0, u1, v0, v1,
                1.0f, 1.0f, 1.0f, 1.0f);

        // 重置全局颜色
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    public void drawStringWithShadow(DrawContext context, String text, float x, float y, int color, float extraScale) {
        int shadowColor = 0xFF000000;
        if ((color >> 24 & 0xFF) < 255) {
            shadowColor = (color & 0xFF000000) | 0x000000;
        }
        drawString(context, text, x + 1, y + 1, shadowColor, extraScale);
        drawString(context, text, x, y, color, extraScale);
    }

    public int getStringWidth(String text, float extraScale) {
        return Math.round(fontData.getStringWidth(text) * fontData.alignmentScale * extraScale);
    }

    public void drawString(DrawContext context, String text, float x, float y, int color) {
        drawString(context, text, x, y, color, 1.0f);
    }

    public int getStringWidth(String text) {
        return getStringWidth(text, 1.0f);
    }

    public FontData getFontData() {
        return fontData;
    }

    public void close() {
        if (fontData != null) {
            fontData.close();
        }
    }
}
