package com.example.darksoulsstylepatch.client.font;

import static net.minecraft.client.gl.RenderPipelines.*;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2f;

public class FontRenderer {
    private final FontData fontData;
    private final Matrix3x2f tempMatrix = new Matrix3x2f();

    public FontRenderer(FontData fontData) {
        this.fontData = fontData;
    }

    public void drawString(DrawContext context, String text, float x, float y, int color, float extraScale) {
        int alpha = (color >> 24) & 0xFF;
        if (alpha == 0 || text.isEmpty() || fontData.getAtlasTextureId() == null) return;

        tempMatrix.set(context.getMatrices());
        context.getMatrices().translate(x, y);

        float totalScale = 1.0f / fontData.resolution * fontData.alignmentScale * extraScale;
        context.getMatrices().scale(totalScale, totalScale);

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

            context.drawTexture(
                    GUI_TEXTURED,
                    fontData.getAtlasTextureId(),
                    (int) drawX, (int) drawY,
                    ch.u, ch.v,
                    ch.rasterWidth, ch.rasterHeight,
                    fontData.getAtlasWidth(), fontData.getAtlasHeight(),
                    color
            );

            currentX += ch.baseAdvance * fontData.resolution;
        }

        context.getMatrices().set(tempMatrix);
    }

    public void drawStringWithOutline(DrawContext context, String text, float x, float y, int textColor, int outlineColor, float extraScale) {
        int alpha = (textColor >> 24) & 0xFF;
        if (alpha == 0 || text.isEmpty() || fontData.getAtlasTextureId() == null) return;

        Identifier outlineTextureId = fontData.getOutlineAtlasTextureId();
        if (outlineTextureId == null) {
            drawString(context, text, x, y, textColor, extraScale);
            return;
        }

        tempMatrix.set(context.getMatrices());
        context.getMatrices().translate(x, y);

        float totalScale = 1.0f / fontData.resolution * fontData.alignmentScale * extraScale;
        context.getMatrices().scale(totalScale, totalScale);

        float baseY = fontData.baseAscent * fontData.resolution;
        float currentX = 0.0f;

        for (char c : text.toCharArray()) {
            FontChar ch = fontData.getOrCreateGlyph(c);

            if (ch == null || ch.outlineRasterWidth == 0 || ch.outlineRasterHeight == 0) {
                currentX += ch != null ? ch.baseAdvance * fontData.resolution : 8;
                continue;
            }

            float drawX = currentX + ch.outlineBaseXOffset * fontData.resolution;
            float drawY = baseY + ch.outlineBaseYOffset * fontData.resolution;

            context.drawTexture(
                    GUI_TEXTURED,
                    outlineTextureId,
                    (int) drawX, (int) drawY,
                    ch.outlineU, ch.outlineV,
                    ch.outlineRasterWidth, ch.outlineRasterHeight,
                    fontData.getAtlasWidth(), fontData.getAtlasHeight(),
                    outlineColor
            );

            currentX += ch.baseAdvance * fontData.resolution;
        }

        currentX = 0.0f;

        for (char c : text.toCharArray()) {
            FontChar ch = fontData.getOrCreateGlyph(c);

            if (ch == null || ch.rasterWidth == 0 || ch.rasterHeight == 0) {
                currentX += ch != null ? ch.baseAdvance * fontData.resolution : 8;
                continue;
            }

            float drawX = currentX + ch.baseXOffset * fontData.resolution;
            float drawY = baseY + ch.baseYOffset * fontData.resolution;

            context.drawTexture(
                    GUI_TEXTURED,
                    fontData.getAtlasTextureId(),
                    (int) drawX, (int) drawY,
                    ch.u, ch.v,
                    ch.rasterWidth, ch.rasterHeight,
                    fontData.getAtlasWidth(), fontData.getAtlasHeight(),
                    textColor
            );

            currentX += ch.baseAdvance * fontData.resolution;
        }

        context.getMatrices().set(tempMatrix);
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