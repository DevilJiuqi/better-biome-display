package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.config.ResourceValidator;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Locale;

/** 全局设置界面选中超限本地文件时的聊天框提示。 */
public final class LocalLimitNotice {
    private LocalLimitNotice() {}

    public static void warnFont(String name) {
        try {
            File file = findLocalFile("fonts", name, ".ttf", ".otf");
            if (file == null) return;
            long max = ResourceValidator.getMaxLocalFileBytes();
            if (file.length() > max) {
                send(Component.translatable("better-biome-display.local_font_too_large",
                        displayName(name), formatMb(file.length()), formatMb(max)));
            }
        } catch (Exception ignored) {
        }
    }

    public static void warnSound(String name) {
        try {
            File file = findLocalFile("sounds", name, ".ogg");
            if (file == null) return;
            long max = Math.min(ResourceValidator.getMaxLocalFileBytes(), ResourceValidator.MAX_SOUND_BYTES);
            if (file.length() > max) {
                send(Component.translatable("better-biome-display.local_sound_too_large",
                        displayName(name), formatMb(file.length()), formatMb(max)));
            }
        } catch (Exception ignored) {
        }
    }

    public static void warnImage(String name) {
        try {
            File file = findLocalFile("backgrounds", name, ".png");
            if (file == null) return;
            long maxBytes = ResourceValidator.getMaxLocalImageBytes();
            if (file.length() > maxBytes) {
                send(Component.translatable("better-biome-display.local_image_too_large",
                        displayName(name), formatMb(file.length()), formatMb(maxBytes)));
                return;
            }
            int[] size = readPngSize(file);
            if (size == null || size[0] <= 0 || size[1] <= 0) return;
            long pixels = (long) size[0] * (long) size[1];
            long maxPixels = ResourceValidator.getMaxLocalImagePixels();
            if (pixels > maxPixels) {
                send(Component.translatable("better-biome-display.local_image_too_many_pixels",
                        displayName(name), size[0], size[1], pixels, maxPixels));
            }
        } catch (Exception ignored) {
        }
    }

    private static void send(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            mc.player.displayClientMessage(message, false);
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
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || name == null) return null;
        String n = name.trim();
        if (n.isEmpty() || "默认".equals(n) || "无".equals(n) || "空".equals(n)) return null;
        File dir = new File(mc.gameDirectory, "config/better-biome-display/" + subDir);
        if (!dir.isDirectory()) return null;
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
