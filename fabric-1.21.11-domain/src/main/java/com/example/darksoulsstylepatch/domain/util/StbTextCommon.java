package com.example.darksoulsstylepatch.domain.util;

/**
 * STB 字体相关公共常量与算法（**双端共用**）。
 *
 * 为什么要有这个类：
 *   - 客户端渲染字体要用（client/font/FontData、GlyphAtlas）
 *   - 服务端画"领域名贴图"也要用（domain/util/DomainNameTexture）
 *   - 但它们物理上分属两个源集（src/main / src/client），客户端能看到服务端，
 *     服务端看不到客户端。所以把"两边都要用"的这几样抽到 main 侧。
 *
 * ⚠️ 关键约束：**全工程只能有一份 STB_LOCK**。
 *    以前踩过的坑：分别 new Object() 会变成两把锁 → 服务端光栅化与客户端渲染并发进入 STB
 *    → jemalloc 堆损坏 → 随机 native 崩溃。
 *    FontData.STB_LOCK 与 FontLoader 里的引用都已改为指向本类的同一个对象。
 */
public final class StbTextCommon {

    private StbTextCommon() {
    }

    /**
     * STB 全局锁：LWJGL STB 库在多线程并发光栅化时可能破坏堆。
     * 用同一把锁串行化所有 STB 调用，避免 jemalloc 堆损坏导致的随机 native 崩溃。
     * <p>
     * FontData / FontLoader / DomainNameTexture 全部使用<b>同一个</b>对象。
     */
    public static final Object STB_LOCK = new Object();

    /** 描边半径系数：outlineRadius = outlineThickness * 本系数 * min(resolution, 8)。 */
    public static final float OUTLINE_THICKNESS_COEFFICIENT = 0.15f;

    /** 轮廓"核心"阈值：原字形 alpha >= 本值时视为字芯（保留原样），否则画成黑色描边。 */
    public static final int THRESHOLD = 128;

    /**
     * 横向膨胀：每个像素取 [x-radius, x+radius] 范围内的最大 alpha。
     * 纯 CPU、无任何外部依赖，服务端可用。
     */
    public static byte[] horizontalDilate(byte[] bitmap, int width, int height, int radius) {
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

    /**
     * 纵向膨胀：每个像素取 [y-radius, y+radius] 范围内的最大 alpha。
     * 与 {@link #horizontalDilate} 配合，两遍近似得到方形膨胀。
     */
    public static byte[] verticalDilate(byte[] bitmap, int width, int height, int radius) {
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
}
