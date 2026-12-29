package com.example.darksoulsstylepatch.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 从 ModConfig 提取的纯数据 POJO 类，供所有平台/版本模块共享。
 * 这些类不依赖任何 Minecraft API，可以在 Fabric / Forge / NeoForge 间复用。
 */
public class DataTypes {

    // ==================== 枚举 ====================

    public enum ModuleEditor {
        DISABLED, ENABLED, DIMENSION
    }

    public enum StageEditor {
        DISABLED, ENABLED
    }

    public enum TextAlign {
        LEFT, CENTER, RIGHT
    }

    // ==================== 接口 ====================

    public interface IDisplayConfig {
        Stage getFadeInStage();
        Stage getFadeOutStage();
    }

    public interface IBackgroundConfig {
        Stage getFadeInStage();
        Stage getFadeOutStage();
    }

    // ==================== Stage 数据类 ====================

    public static class Stage {
        public int x;
        public int y;
        public int r;
        public int g;
        public int b;
        public float opacity;
        public float time;
        public float scaleX;
        public float scaleY;
        public boolean shadow;

        public Stage() {
            this.x = 0;
            this.y = 0;
            this.r = 255;
            this.g = 255;
            this.b = 255;
            this.opacity = 1.0f;
            this.time = 2.0f;
            this.scaleX = 1.0f;
            this.scaleY = 1.0f;
            this.shadow = true;
        }
    }

    // ==================== 字体配置 ====================

    public static class FontConfig {
        @SerializedName("selectedFont")
        public String selectedFont = "default";
        @SerializedName("fontResolution")
        public int fontResolution = 64;
    }

    // ==================== UsedFiles ====================

    public static class UsedFiles {
        public List<String> files = new ArrayList<>();
    }

    // ==================== 群系显示配置 ====================

    public static class BiomeDisplayConfig implements IDisplayConfig {
        @SerializedName("Biomes")
        public Map<String, Boolean> biomes = new HashMap<>();
        @SerializedName("customName")
        public String customName = "BiomeName";

        @SerializedName("fadeInStage")
        public Stage fadeInStage = new Stage();
        @SerializedName("fadeOutStage")
        public Stage fadeOutStage;

        @SerializedName("PosX")
        public int posX = 0;
        @SerializedName("PosY")
        public int posY = 0;
        @SerializedName("Alignment")
        public TextAlign alignment = TextAlign.LEFT;
        @SerializedName("enabled")
        public boolean enabled = false;
        @SerializedName("offsetX")
        public int offsetX = 0;
        @SerializedName("offsetY")
        public int offsetY = 0;

        public BiomeDisplayConfig() {
            fadeOutStage = new Stage();
            fadeOutStage.opacity = 0.0f;
        }

        @Override
        public Stage getFadeInStage() { return fadeInStage; }
        @Override
        public Stage getFadeOutStage() { return fadeOutStage; }
    }

    // ==================== 维度显示配置 ====================

    public static class DimensionDisplayConfig implements IDisplayConfig {
        @SerializedName("Dimensions")
        public Map<String, CustomDimensionConfig> dimensions = new HashMap<>();
        @SerializedName("customName")
        public String customName = "DimensionName";

        @SerializedName("fadeInStage")
        public Stage fadeInStage = new Stage();
        @SerializedName("fadeOutStage")
        public Stage fadeOutStage;

        @SerializedName("PosX")
        public int posX = 0;
        @SerializedName("PosY")
        public int posY = 0;
        @SerializedName("Alignment")
        public TextAlign alignment = TextAlign.LEFT;
        @SerializedName("enabled")
        public boolean enabled = false;
        @SerializedName("offsetX")
        public int offsetX = 0;
        @SerializedName("offsetY")
        public int offsetY = 0;

        public DimensionDisplayConfig() {
            fadeOutStage = new Stage();
            fadeOutStage.opacity = 0.0f;
        }

        @Override
        public Stage getFadeInStage() { return fadeInStage; }
        @Override
        public Stage getFadeOutStage() { return fadeOutStage; }

        public static class CustomDimensionConfig {
            @SerializedName("enabled")
            public boolean enabled = false;
            @SerializedName("customNameOverride")
            public String customNameOverride = "";

            public CustomDimensionConfig() {}
        }
    }

    // ==================== 背景显示配置 ====================

    public static class BackgroundDisplayConfig {
        @SerializedName("Background")
        public boolean enabled = false;
    }

    // ==================== 群系背景配置 ====================

    public static class BiomeBackgroundConfig implements IBackgroundConfig {
        @SerializedName("Biomes")
        public Map<String, Boolean> biomes = new HashMap<>();
        @SerializedName("fadeInStage")
        public Stage fadeInStage = new Stage();
        @SerializedName("fadeOutStage")
        public Stage fadeOutStage;

        @SerializedName("r")
        public int r = 0;
        @SerializedName("g")
        public int g = 0;
        @SerializedName("b")
        public int b = 0;
        @SerializedName("opacity")
        public float opacity = 0.5f;
        @SerializedName("time")
        public float time = 2.0f;
        @SerializedName("screenWidth")
        public int screenWidth = 1920;
        @SerializedName("screenHeight")
        public int screenHeight = 1080;
        @SerializedName("enabled")
        public boolean enabled = false;

        public BiomeBackgroundConfig() {
            fadeOutStage = new Stage();
            fadeOutStage.opacity = 0.0f;
        }

        @Override
        public Stage getFadeInStage() { return fadeInStage; }
        @Override
        public Stage getFadeOutStage() { return fadeOutStage; }
    }

    // ==================== 维度背景配置 ====================

    public static class DimensionBackgroundConfig implements IBackgroundConfig {
        @SerializedName("Dimensions")
        public Map<String, CustomDimensionBackground> dimensions = new HashMap<>();
        @SerializedName("fadeInStage")
        public Stage fadeInStage = new Stage();
        @SerializedName("fadeOutStage")
        public Stage fadeOutStage;

        @SerializedName("r")
        public int r = 0;
        @SerializedName("g")
        public int g = 0;
        @SerializedName("b")
        public int b = 0;
        @SerializedName("opacity")
        public float opacity = 0.5f;
        @SerializedName("time")
        public float time = 2.0f;
        @SerializedName("screenWidth")
        public int screenWidth = 1920;
        @SerializedName("screenHeight")
        public int screenHeight = 1080;
        @SerializedName("enabled")
        public boolean enabled = false;

        public DimensionBackgroundConfig() {
            fadeOutStage = new Stage();
            fadeOutStage.opacity = 0.0f;
        }

        @Override
        public Stage getFadeInStage() { return fadeInStage; }
        @Override
        public Stage getFadeOutStage() { return fadeOutStage; }
    }

    // ==================== 自定义维度背景 ====================

    public static class CustomDimensionBackground {
        @SerializedName("r")
        public int r = 0;
        @SerializedName("g")
        public int g = 0;
        @SerializedName("b")
        public int b = 0;
        @SerializedName("opacity")
        public float opacity = 0.5f;
        @SerializedName("enabled")
        public boolean enabled = false;
    }

    // ==================== 音效配置 ====================

    public static class SoundDisplayConfig {
        @SerializedName("Sound")
        public boolean enabled = false;
    }

    public static class BiomeSoundConfig {
        @SerializedName("Biomes")
        public Map<String, Boolean> biomes = new HashMap<>();
        @SerializedName("soundId")
        public String soundId = "";
        @SerializedName("volume")
        public float volume = 1.0f;
        @SerializedName("pitch")
        public float pitch = 1.0f;
        @SerializedName("fadeTime")
        public float fadeTime = 2.0f;
        @SerializedName("enabled")
        public boolean enabled = false;
    }

    public static class DimensionSoundConfig {
        @SerializedName("Dimensions")
        public Map<String, CustomDimensionSound> dimensions = new HashMap<>();
        @SerializedName("soundId")
        public String soundId = "";
        @SerializedName("volume")
        public float volume = 1.0f;
        @SerializedName("pitch")
        public float pitch = 1.0f;
        @SerializedName("fadeTime")
        public float fadeTime = 2.0f;
        @SerializedName("enabled")
        public boolean enabled = false;
    }

    public static class CustomDimensionSound {
        @SerializedName("soundId")
        public String soundId = "";
        @SerializedName("volume")
        public float volume = 1.0f;
        @SerializedName("pitch")
        public float pitch = 1.0f;
        @SerializedName("fadeTime")
        public float fadeTime = 2.0f;
        @SerializedName("enabled")
        public boolean enabled = false;
    }

    // ==================== 预设数据（整体配置快照） ====================

    public static class PresetData {
        public FontConfig font;
        public BiomeDisplayConfig biomeDisplay;
        public DimensionDisplayConfig dimensionDisplay;
        public BackgroundDisplayConfig backgroundDisplay;
        public BiomeBackgroundConfig biomeBackground;
        public DimensionBackgroundConfig dimensionBackground;
        public SoundDisplayConfig sound;
        public BiomeSoundConfig biomeSound;
        public DimensionSoundConfig dimensionSound;
    }
}
