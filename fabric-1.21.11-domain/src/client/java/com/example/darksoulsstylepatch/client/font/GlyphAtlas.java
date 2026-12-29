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
    /** 字形"实心核心"的 alpha 阈值（描边环 = 核心之外、膨胀之内）——服务端贴图生成也按同一阈值。 */
    /**
     * 轮廓"核心"阈值：指向 {@link com.example.darksoulsstylepatch.domain.util.StbTextCommon}，
     * 保证服务端贴图生成与客户端渲染判定口径完全一致。
     */
    public static final int THRESHOLD = com.example.darksoulsstylepatch.domain.util.StbTextCommon.THRESHOLD;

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

    /** [画布复用] 已使用区域（保留：供将来"带所有权"的画布复用使用；当前不使用）。 */

    public GlyphAtlas(Identifier textureId) {
        this.textureId = textureId;
        this.outlineTextureId = Identifier.of(textureId.getNamespace(), textureId.getPath() + "_outline");

        // 新分配的 NativeImage 本身就是全 0（透明）：以前这里各扫 2048×2048 一遍（共 840 万次 setColor）
        // 纯属浪费，且拖清晰度时会反复执行 → 去掉。
        this.image = new NativeImage(ATLAS_SIZE, ATLAS_SIZE, true);
        this.outlineImage = new NativeImage(ATLAS_SIZE, ATLAS_SIZE, true);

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

    /**
     * 横向膨胀。实现已移到 {@link com.example.darksoulsstylepatch.domain.util.StbTextCommon}
     * （服务端画领域名贴图要用同一套算法），这里只做转发，保证**全工程只有一份实现**。
     */
    public static byte[] horizontalDilate(byte[] bitmap, int width, int height, int radius) {
        return com.example.darksoulsstylepatch.domain.util.StbTextCommon
                .horizontalDilate(bitmap, width, height, radius);
    }

    /** 纵向膨胀。转发到 {@link com.example.darksoulsstylepatch.domain.util.StbTextCommon}。 */
    public static byte[] verticalDilate(byte[] bitmap, int width, int height, int radius) {
        return com.example.darksoulsstylepatch.domain.util.StbTextCommon
                .verticalDilate(bitmap, width, height, radius);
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
        // 通过 TextureManager 注销纹理，由其统一释放 GL 纹理 + NativeImage。
        // 注意：绝不能在此直接 image.close()/outlineImage.close()——
        // NativeImageBackedTexture 持有并注册了同一个 image，直接 close 会导致
        // 之后 TextureManager 销毁纹理时二次释放（double free）→ jemalloc 堆损坏 → 随机 native 崩溃。
        net.minecraft.client.texture.TextureManager tm = MinecraftClient.getInstance().getTextureManager();
        try {
            tm.destroyTexture(textureId);
        } catch (Exception ignored) {
        }
        try {
            tm.destroyTexture(outlineTextureId);
        } catch (Exception ignored) {
        }
    }
}

