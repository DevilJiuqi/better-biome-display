package com.example.darksoulsstylepatch.client.font;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import java.util.function.Supplier;

/**
 * 动态字形图集（Shelf Packing 算法）
 * 支持独立轮廓图集，实现实时调整轮廓厚度
 */
public class GlyphAtlas {
    private static final int ATLAS_SIZE = 2048;
    private static final int PADDING = 4;
    private static final int THRESHOLD = 128;

    private final NativeImage image;
    private final NativeImageBackedTexture texture;
    private final Identifier textureId;

    private final NativeImage outlineImage;
    private final NativeImageBackedTexture outlineTexture;
    private final Identifier outlineTextureId;

    private int currentX = PADDING;
    private int currentY = PADDING;
    private int currentRowHeight = 0;

    private int outlineCurrentX = PADDING;
    private int outlineCurrentY = PADDING;
    private int outlineCurrentRowHeight = 0;

    public GlyphAtlas(Identifier textureId) {
        this.textureId = textureId;
        this.outlineTextureId = Identifier.of(textureId.getNamespace(), textureId.getPath() + "_outline");

        this.image = new NativeImage(ATLAS_SIZE, ATLAS_SIZE, true);
        for (int y = 0; y < ATLAS_SIZE; y++) {
            for (int x = 0; x < ATLAS_SIZE; x++) {
                image.setColor(x, y, 0x00000000);
            }
        }

        this.outlineImage = new NativeImage(ATLAS_SIZE, ATLAS_SIZE, true);
        for (int y = 0; y < ATLAS_SIZE; y++) {
            for (int x = 0; x < ATLAS_SIZE; x++) {
                outlineImage.setColor(x, y, 0x00000000);
            }
        }

        Supplier<String> nameSupplier = () -> textureId.toString();
        this.texture = new NativeImageBackedTexture(nameSupplier, image);
        MinecraftClient.getInstance().getTextureManager().registerTexture(textureId, texture);

        Supplier<String> outlineNameSupplier = () -> outlineTextureId.toString();
        this.outlineTexture = new NativeImageBackedTexture(outlineNameSupplier, outlineImage);
        MinecraftClient.getInstance().getTextureManager().registerTexture(outlineTextureId, outlineTexture);
    }

    public int[] addGlyph(int width, int height, byte[] bitmap) {
        if (currentX + width + PADDING * 2 > ATLAS_SIZE) {
            currentY += currentRowHeight + PADDING * 2;
            currentX = PADDING;
            currentRowHeight = 0;
        }

        if (currentY + height + PADDING * 2 > ATLAS_SIZE) {
            return null;
        }

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int alpha = bitmap[y * width + x] & 0xFF;
                if (alpha > 0) {
                    image.setColor(currentX + PADDING + x, currentY + PADDING + y, (alpha << 24) | 0xFFFFFF);
                }
            }
        }

        int[] result = {currentX + PADDING, currentY + PADDING};

        if (height > currentRowHeight) {
            currentRowHeight = height;
        }

        currentX += width + PADDING * 2;
        texture.upload();

        return result;
    }

    /**
     * 添加轮廓到位图
     * @param width 原始宽度
     * @param height 原始高度
     * @param bitmap 原始位图
     * @param outlineRadius 膨胀半径（光栅化像素）
     * @return [u, v, newWidth, newHeight] 像素坐标和新尺寸，null表示图集满了
     */
    public int[] addOutlineGlyph(int width, int height, byte[] bitmap, int outlineRadius) {
        int padding = outlineRadius * 2;
        int newWidth = width + padding;
        int newHeight = height + padding;

        if (outlineCurrentX + newWidth + PADDING * 2 > ATLAS_SIZE) {
            outlineCurrentY += outlineCurrentRowHeight + PADDING * 2;
            outlineCurrentX = PADDING;
            outlineCurrentRowHeight = 0;
        }

        if (outlineCurrentY + newHeight + PADDING * 2 > ATLAS_SIZE) {
            return null;
        }

        byte[] paddedOrig = new byte[newWidth * newHeight];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                paddedOrig[(y + outlineRadius) * newWidth + (x + outlineRadius)] = bitmap[y * width + x];
            }
        }

        byte[] expanded = horizontalDilate(paddedOrig, newWidth, newHeight, outlineRadius);
        byte[] dilated = verticalDilate(expanded, newWidth, newHeight, outlineRadius);

        for (int y = 0; y < newHeight; y++) {
            for (int x = 0; x < newWidth; x++) {
                int idx = y * newWidth + x;
                int origAlpha = paddedOrig[idx] & 0xFF;
                int dilatedAlpha = dilated[idx] & 0xFF;

                int color;
                if (origAlpha >= THRESHOLD) {
                    color = 0x00000000;
                } else if (dilatedAlpha > 0) {
                    color = (dilatedAlpha << 24) | 0x000000;
                } else {
                    color = 0x00000000;
                }

                outlineImage.setColor(outlineCurrentX + PADDING + x, outlineCurrentY + PADDING + y, color);
            }
        }

        int[] result = {outlineCurrentX + PADDING, outlineCurrentY + PADDING, newWidth, newHeight};

        if (newHeight > outlineCurrentRowHeight) {
            outlineCurrentRowHeight = newHeight;
        }

        outlineCurrentX += newWidth + PADDING * 2;
        outlineTexture.upload();

        return result;
    }

    private static byte[] horizontalDilate(byte[] bitmap, int width, int height, int radius) {
        byte[] result = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int maxAlpha = 0;
                int startX = Math.max(0, x - radius);
                int endX = Math.min(width - 1, x + radius);
                for (int dx = startX; dx <= endX; dx++) {
                    int alpha = bitmap[y * width + dx] & 0xFF;
                    if (alpha > maxAlpha) {
                        maxAlpha = alpha;
                    }
                }
                result[y * width + x] = (byte) maxAlpha;
            }
        }
        return result;
    }

    private static byte[] verticalDilate(byte[] bitmap, int width, int height, int radius) {
        byte[] result = new byte[width * height];
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                int maxAlpha = 0;
                int startY = Math.max(0, y - radius);
                int endY = Math.min(height - 1, y + radius);
                for (int dy = startY; dy <= endY; dy++) {
                    int alpha = bitmap[dy * width + x] & 0xFF;
                    if (alpha > maxAlpha) {
                        maxAlpha = alpha;
                    }
                }
                result[y * width + x] = (byte) maxAlpha;
            }
        }
        return result;
    }

    public Identifier getTextureId() {
        return textureId;
    }

    public Identifier getOutlineTextureId() {
        return outlineTextureId;
    }

    public int getWidth() {
        return ATLAS_SIZE;
    }

    public int getHeight() {
        return ATLAS_SIZE;
    }

    public void close() {
        image.close();
        outlineImage.close();
    }
}

