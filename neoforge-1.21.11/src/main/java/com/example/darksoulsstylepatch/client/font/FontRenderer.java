package com.example.darksoulsstylepatch.client.font;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;

public class FontRenderer {
    private final FontData fontData;

    public FontRenderer(FontData fontData) {
        this.fontData = fontData;
    }

    public void drawString(GuiGraphics context, String text, float x, float y, int color, float extraScale) {
        if (text.isEmpty() || fontData.getAtlasTextureId() == null) return;

        context.pose().pushMatrix();
        context.pose().translate(x, y);

        float totalScale = 1.0f / fontData.resolution * fontData.alignmentScale * extraScale;
        context.pose().scale(totalScale, totalScale);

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

        context.pose().popMatrix();
    }

    public void drawStringWithOutline(GuiGraphics context, String text, float x, float y, int textColor, int outlineColor, float extraScale) {
        if (text.isEmpty() || fontData.getAtlasTextureId() == null) return;

        Identifier outlineTextureId = fontData.getOutlineAtlasTextureId();
        if (outlineTextureId == null) {
            drawString(context, text, x, y, textColor, extraScale);
            return;
        }

        context.pose().pushMatrix();
        context.pose().translate(x, y);

        float totalScale = 1.0f / fontData.resolution * fontData.alignmentScale * extraScale;
        context.pose().scale(totalScale, totalScale);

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

        context.pose().popMatrix();
    }

    /**
     * 绘制带纹理和颜色的四边形
     * 颜色/透明度直接通过 blit 的颜色参数传递（替代已移除的 setShaderColor）
     */
    private void drawTexturedQuad(GuiGraphics context, Identifier textureId,
                                  float x, float y, int width, int height,
                                  float u, float v, int texW, int texH,
                                  int color) {
        int x1i = (int) x;
        int y1i = (int) y;

        // 带顶点颜色（含 alpha）的 blit：参数为 pipeline, id, x, y, u, v, width, height, uvWidth, uvHeight, texW, texH, color
        context.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, textureId,
                x1i, y1i,
                u, v,
                width, height,
                width, height,
                texW, texH,
                color);
    }

    public void drawStringWithShadow(GuiGraphics context, String text, float x, float y, int color, float extraScale) {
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

    public void drawString(GuiGraphics context, String text, float x, float y, int color) {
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
