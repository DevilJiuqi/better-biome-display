package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.config.ResourceValidator;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Locale;

/**
 * 全局设置界面（非领域模式）选中本地自定义文件时，如果文件超出本地大小/像素上限，
 * 在聊天框提示玩家为什么不会生效（此前只有领域保存上传时才有提示）。
 */
public final class LocalLimitNotice {
    private LocalLimitNotice() {}

    /** 选中的本地字体是否超过本地单文件上限。 */
    public static void warnFont(String name) {
        try {
            File file = findLocalFile("fonts", name, ".ttf", ".otf");
            if (file == null) return;
            long max = ResourceValidator.getMaxLocalFileBytes();
            if (file.length() > max) {
                send(Text.translatable("better-biome-display.local_font_too_large",
                        displayName(name), formatMb(file.length()), formatMb(max)));
            }
        } catch (Exception ignored) {
        }
    }

    /** 选中的本地音效是否超过本地单文件上限（同时受音效结构校验硬上限 64MB 约束）。 */
    public static void warnSound(String name) {
        try {
            File file = findLocalFile("sounds", name, ".ogg");
            if (file == null) return;
            long max = Math.min(ResourceValidator.getMaxLocalFileBytes(), ResourceValidator.MAX_SOUND_BYTES);
            if (file.length() > max) {
                send(Text.translatable("better-biome-display.local_sound_too_large",
                        displayName(name), formatMb(file.length()), formatMb(max)));
            }
        } catch (Exception ignored) {
        }
    }

    /** 选中的本地背景图片是否超过本地文件大小上限或总像素数上限。 */
    public static void warnImage(String name) {
        try {
            File file = findLocalFile("backgrounds", name, ".png");
            if (file == null) return;
            long maxBytes = ResourceValidator.getMaxLocalImageBytes();
            if (file.length() > maxBytes) {
                send(Text.translatable("better-biome-display.local_image_too_large",
                        displayName(name), formatMb(file.length()), formatMb(maxBytes)));
                return;
            }
            int[] size = readPngSize(file);
            if (size == null || size[0] <= 0 || size[1] <= 0) return;
            long pixels = (long) size[0] * (long) size[1];
            long maxPixels = ResourceValidator.getMaxLocalImagePixels();
            if (pixels > maxPixels) {
                send(Text.translatable("better-biome-display.local_image_too_many_pixels",
                        displayName(name), size[0], size[1], pixels, maxPixels));
            }
        } catch (Exception ignored) {
        }
    }

    private static void send(Text message) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.player != null) {
            mc.player.sendMessage(message, false);
        }
    }

    private static String displayName(String name) {
        return name == null ? "" : name.trim();
    }

    private static String formatMb(long bytes) {
        double v = bytes / 1048576.0;
        if (Math.abs(v - Math.rint(v)) < 1e-6) return String.valueOf((long) Math.rint(v));
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private static File findLocalFile(String subDir, String name, String... exts) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || name == null) return null;
        String n = name.trim();
        if (n.isEmpty() || "默认".equals(n) || "无".equals(n) || "空".equals(n)) return null;
        File dir = new File(mc.runDirectory, "config/better-biome-display/" + subDir);
        if (!dir.isDirectory()) return null;

        // 允许名字自带扩展名
        for (String ext : exts) {
            if (n.toLowerCase(Locale.ROOT).endsWith(ext)) {
                File direct = new File(dir, n);
                if (direct.isFile()) return direct;
                n = n.substring(0, n.length() - ext.length());
                break;
            }
        }
        for (String ext : exts) {
            File f = new File(dir, n + ext);
            if (f.isFile()) return f;
        }
        // Windows 下大小写不敏感兜底
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) continue;
                for (String ext : exts) {
                    if (f.getName().equalsIgnoreCase(n + ext)) return f;
                }
            }
        }
        return null;
    }

    /** 只读 PNG 头部 24 字节拿宽高；非 PNG/读取失败返回 null。 */
    private static int[] readPngSize(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] h = new byte[24];
            int n = 0;
            while (n < 24) {
                int r = in.read(h, n, 24 - n);
                if (r <= 0) break;
                n += r;
            }
            if (n < 24) return null;
            if ((h[0] & 0xFF) != 0x89 || h[1] != 'P' || h[2] != 'N' || h[3] != 'G'
                    || (h[4] & 0xFF) != 0x0D || (h[5] & 0xFF) != 0x0A
                    || (h[6] & 0xFF) != 0x1A || (h[7] & 0xFF) != 0x0A) return null;
            if (h[12] != 'I' || h[13] != 'H' || h[14] != 'D' || h[15] != 'R') return null;
            int w = ((h[16] & 0xFF) << 24) | ((h[17] & 0xFF) << 16)
                    | ((h[18] & 0xFF) << 8) | (h[19] & 0xFF);
            int hh = ((h[20] & 0xFF) << 24) | ((h[21] & 0xFF) << 16)
                    | ((h[22] & 0xFF) << 8) | (h[23] & 0xFF);
            return new int[]{w, hh};
        } catch (Exception e) {
            return null;
        }
    }
}
