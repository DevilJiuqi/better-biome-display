package com.example.darksoulsstylepatch.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.google.gson.annotations.SerializedName;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 配置类：三模块版本（字体+背景+音效）
public class ModConfig {
    // 全局Gson实例（用于序列化/反序列化）
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    // ========== 客户端回调钩子（服务端为 null，纯服务端安全） ==========
    // 这些原本是 main 直接调用客户端类（HudRenderer / DspClientMod）的地方。
    // 改为回调后 main 不再静态引用任何客户端类，客户端启动时把实现挂上来。
    /** 配置变更 → 客户端需要刷新 HUD 缓存（HudRenderer.markConfigDirty）。 */
    public static Runnable onConfigChanged = null;
    /** 配置保存后 → 客户端需要重置 HUD 冷却状态（HudRenderer.resetAllCooldownState）。 */
    public static Runnable onCooldownReset = null;
    /** 清理不存在的自定义维度（DspClientMod.cleanInvalidCustomDimensions）。 */
    public static Runnable onInvalidDimensionsClean = null;

    // 配置文件路径（使用Minecraft运行目录作为基础）
    private static File BASE_CONFIG_FILE;
    private static File PRESETS_FILE;
    
    // 预设目录（存放独立预设文件和导出的压缩包）
    // 注意：这是"当前生效"的目录——限制模式下会指向 PRESETS_DIR_RESTRICT（隔离目录），
    // 所有读写预设的代码都读取本字段，因此切换目录后自动生效，无需改动各调用点。
    public static File PRESETS_DIR;

    /** 常规预设目录（未启用限制模式时使用）。 */
    private static File PRESETS_DIR_NORMAL;

    /** 限制模式专用预设目录（与常规目录隔离；只放仅引用服务器资源库文件的预设）。 */
    private static File PRESETS_DIR_RESTRICT;

    /** 是否处于"限制模式预设目录"（由领域模块按当前服务器限制模式状态设置）。 */
    private static boolean restrictPresetsActive = false;

    /**
     * "预设选择框需要清空显示"标记：切换预设目录（常规 ↔ 限制模式）时置位，
     * 设置界面每帧消费一次，只把选择框显示恢复为"未选择"，
     * 不改动当前正在使用的字体/背景/音效参数。
     */
    private static volatile boolean presetSelectionClearPending = false;

    /** 消费"清空预设选择框显示"标记（返回 true 表示需要清空一次）。 */
    public static boolean consumePresetSelectionClearPending() {
        if (!presetSelectionClearPending) return false;
        presetSelectionClearPending = false;
        return true;
    }

    /** 预设版本号：每次重新加载预设 +1（设置界面的预设下拉据此自动刷新列表）。 */
    private static volatile long presetsVersion = 0;

    public static long getPresetsVersion() {
        return presetsVersion;
    }

    /** 当前生效的预设目录（限制模式下为隔离目录）。 */
    public static File getPresetsDir() {
        return PRESETS_DIR;
    }

    /** 是否启用"限制模式预设目录"。 */
    public static boolean isRestrictPresetsActive() {
        return restrictPresetsActive;
    }

    /**
     * 切换"限制模式预设目录"（进入/退出限制模式服务器时由领域模块调用）。
     * 限制模式下预设引用受限（只允许服务器资源库文件），与常规预设目录隔离，
     * 避免把常规预设（可能引用本地文件）带到限制模式服务器上；切换后重新加载预设列表。
     */
    public static void setRestrictPresetsActive(boolean active) {
        if (restrictPresetsActive == active) return;
        restrictPresetsActive = active;
        if (active && PRESETS_DIR_RESTRICT != null) {
            if (!PRESETS_DIR_RESTRICT.exists()) PRESETS_DIR_RESTRICT.mkdirs();
            PRESETS_DIR = PRESETS_DIR_RESTRICT;
            System.out.println("[BBD] 预设目录切换为限制模式目录：" + PRESETS_DIR_RESTRICT);
        } else if (PRESETS_DIR_NORMAL != null) {
            PRESETS_DIR = PRESETS_DIR_NORMAL;
            System.out.println("[BBD] 预设目录切换为常规目录：" + PRESETS_DIR_NORMAL);
        }
        // 目录换了 → 旧预设名可能不存在：清空"选择框显示"并重新加载列表，
        // 但当前正在使用的字体/背景/音效参数保持不变
        currentPresetName = "";
        presetSelectionClearPending = true;
        loadPresets();
    }

    // ========== 新增：全局模块枚举（所有设置界面共享） ==========
    public static enum ModuleEditor { BIOME, BACKGROUND, SOUND }
    public static ModuleEditor currentGlobalModule = ModuleEditor.BIOME;

    // ========== 新增：全局阶段枚举（所有设置界面共享） ==========
    public static enum StageEditor { FADEIN, STAY, FADEOUT }
    public static StageEditor currentGlobalStage = StageEditor.STAY;

    // ========== 新增：对齐方式枚举 ==========
    public static enum TextAlign { LEFT, CENTER, RIGHT }

    // ========== 公共字体配置（所有模块共享） ==========
    public static FontConfig fontConfig = new FontConfig();

    // 群系显示配置
    public static BiomeDisplayConfig biomeDisplayConfig = new BiomeDisplayConfig();

    // 维度显示配置
    public static DimensionDisplayConfig dimensionDisplayConfig = new DimensionDisplayConfig();

    // ========== 新增：背景显示配置（占位，以后实现） ==========
    public static BackgroundDisplayConfig backgroundDisplayConfig = new BackgroundDisplayConfig();

    // ========== 新增：音效配置（占位，以后实现） ==========
    public static SoundDisplayConfig soundDisplayConfig = new SoundDisplayConfig();

    // ========== 全局配置 ==========
    public static boolean hideHudOnF1 = true;
    
    // 当前选中的预设名（用于下拉框显示）
    public static String currentPresetName = "";

    // 多人玩家资源缓存保留天数（默认 30，范围 3-60；超过未访问的缓存文件启动游戏时自动删除）
    public static int cacheTtlDays = 30;

    // 服务端存档中"玩家上传字体文件"的保留天数（默认 3，范围 1-60；
    // 不被任何领域引用且超过该天数未再上传的字体文件自动删除；被领域引用则永不删除）
    public static int uploadedFontTtlDays = 3;

    // ========== 调试 ==========
    /** 诊断日志（输出完整参数，测试期用）。默认关；改 config.json 后重启生效。 */
    public static boolean debugLog = false;

    // ========== 领域服主可配限制（规格十.6 / 一.12） ==========
    /** 单玩家领域数量上限（自然领域不受限；默认 15，可配 1~1000）。 */
    public static int domainMaxPerPlayer = 15;
    /** 领域合并后单边最长边长上限（默认 500，可配 1~1500）。 */
    public static int domainMaxEdgeLength = 500;
    /** 领域合并后矩形数量上限（默认 128，可配 1~1000）。 */
    public static int domainMaxBoxes = 128;
    /** 单次选区单边最长边长上限（默认 500）。 */
    public static int selectionMaxEdgeLength = 500;
    /** 单次选区矩形数量上限（默认 64）。 */
    public static int selectionMaxBoxes = 64;

    // ========== 修改：预设配置（key=预设名，value=完整预设数据） ==========
    public static Map<String, PresetData> presets = new HashMap<>();

    public static List<String> availableFonts = new ArrayList<>();
    public static List<String> availableSounds = new ArrayList<>();

    // 静态初始化：只初始化列表，文件夹创建和配置加载在客户端启动时进行
    static {
        availableFonts.clear();
        availableFonts.add("默认");
        availableSounds.clear();
        availableSounds.add("无");
    }

    // 初始化方法（由客户端在 MinecraftClient 可用后调用；服务端不会调用它）
    // ⚠️ 运行目录统一走 MinecraftClientRunDir（内部是 FabricLoader.getGameDir）——
    //    main 源集不能直接引用 MinecraftClient，否则专用服务器一进 main 就 NoClassDefFoundError。
    public static void init() {
        File runDir = MinecraftClientRunDir.getRunDir();

        // 设置配置文件路径（使用运行目录）
        BASE_CONFIG_FILE = new File(runDir, "config/better-biome-display/config.json");
        PRESETS_FILE = new File(runDir, "config/better-biome-display/presets.json");
        // 本地自定义文件上限（client-limits.json）读取位置
        ResourceValidator.setConfigDir(new File(runDir, "config/better-biome-display"));
        PRESETS_DIR_NORMAL = new File(runDir, "config/better-biome-display/presets");
        PRESETS_DIR_RESTRICT = new File(runDir, "config/better-biome-display/presets_restrict");
        PRESETS_DIR = restrictPresetsActive ? PRESETS_DIR_RESTRICT : PRESETS_DIR_NORMAL;

        try {
            // 创建配置文件夹
            if (!BASE_CONFIG_FILE.getParentFile().exists()) {
                BASE_CONFIG_FILE.getParentFile().mkdirs();
            }

            // 创建预设文件夹（常规目录 + 限制模式隔离目录，两者都建好，切换时无需再建）
            if (!PRESETS_DIR_NORMAL.exists()) {
                PRESETS_DIR_NORMAL.mkdirs();
            }
            if (PRESETS_DIR_RESTRICT != null && !PRESETS_DIR_RESTRICT.exists()) {
                PRESETS_DIR_RESTRICT.mkdirs();
            }

            // 创建字体文件夹
            File fontsDir = new File(runDir, "config/better-biome-display/fonts");
            if (!fontsDir.exists()) {
                fontsDir.mkdirs();
            }

            // 创建背景文件夹
            File backgroundsDir = new File(runDir, "config/better-biome-display/backgrounds");
            if (!backgroundsDir.exists()) {
                backgroundsDir.mkdirs();
            }

            // 创建音效文件夹
            File soundsDir = new File(runDir, "config/better-biome-display/sounds");
            if (!soundsDir.exists()) {
                soundsDir.mkdirs();
            }

            // 加载基础配置
            loadConfig();

            // 加载预设
            loadPresets();

            // 扫描音效文件夹
            scanSoundFolder();

            // 标记配置变更 → 客户端刷新 HUD 缓存（回调，服务端为 null）
            if (onConfigChanged != null) onConfigChanged.run();
        } catch (Exception e) {
            // 无论发生什么异常，都打印日志但继续运行
            System.err.println("[BBD] 初始化时发生异常，但已被捕获：" + e.getMessage());
            e.printStackTrace();
        }
    }

    // ✅ 修复：扫描字体并提取文件名（不含扩展名）
    public static void scanFontFolder() {
        scanFontFolder(new File(MinecraftClientRunDir.getRunDir(), "config/better-biome-display/fonts/").getAbsolutePath());
    }
    
    public static void scanFontFolder(String folderPath) {
        try {
            File fontDir = new File(folderPath);

            // 创建文件夹（如果不存在）
            if (!fontDir.exists()) {
                fontDir.mkdirs();
            }

            // 扫描文件夹中的字体文件（支持ttf/otf格式）
            File[] fontFiles = fontDir.listFiles((dir, name) ->
                    name.toLowerCase().endsWith(".ttf") || name.toLowerCase().endsWith(".otf")
            );

            // 清空原有列表，保留默认字体
            availableFonts.clear();
            availableFonts.add("默认");

            if (fontFiles != null) {
                for (File file : fontFiles) {
                    String fileName = file.getName();
                    String fontName = fileName.substring(0, fileName.lastIndexOf('.'));
                    availableFonts.add(fontName);
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 扫描字体文件夹时发生异常：" + e.getMessage());
            e.printStackTrace();
            availableFonts.clear();
            availableFonts.add("默认");
        }
    }

    // 扫描音效文件夹并提取文件名（不含扩展名）
    public static void scanSoundFolder() {
        try {
            File soundDir = new File(MinecraftClientRunDir.getRunDir(), "config/better-biome-display/sounds/");
            if (!soundDir.exists()) {
                soundDir.mkdirs();
            }

            File[] soundFiles = soundDir.listFiles((dir, name) ->
                    name.toLowerCase().endsWith(".ogg")
            );

            availableSounds.clear();
            availableSounds.add("无");

            if (soundFiles != null) {
                for (File file : soundFiles) {
                    String fileName = file.getName();
                    String soundName = fileName.substring(0, fileName.lastIndexOf('.'));
                    availableSounds.add(soundName);
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 扫描音效文件夹时发生异常：" + e.getMessage());
            e.printStackTrace();
            availableSounds.clear();
            availableSounds.add("无");
        }
    }

    // 同步配置到全局（保存+重置冷却状态）
    public static void syncToGlobal() {
        try {
            saveConfig();
            // 保存配置后立即重置完整冷却状态（两个模块都重置）→ 回调，服务端为 null
            if (onCooldownReset != null) onCooldownReset.run();
        } catch (Exception e) {
            System.err.println("[BBD] 同步配置时发生异常：" + e.getMessage());
            e.printStackTrace();
        }
    }

    // 加载基础配置（兼容新旧格式）
    public static void loadConfig() {
        if (BASE_CONFIG_FILE.exists()) {
            try (java.io.Reader reader = TextFileIo.reader(BASE_CONFIG_FILE)) {
                // 先读取为JsonObject，判断是新格式还是旧格式
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();

                // 新格式：包含fontConfig、biomeDisplayConfig、dimensionDisplayConfig
                if (root.has("fontConfig") && root.has("biomeDisplayConfig")) {
                    fontConfig = GSON.fromJson(root.get("fontConfig"), FontConfig.class);
                    biomeDisplayConfig = GSON.fromJson(root.get("biomeDisplayConfig"), BiomeDisplayConfig.class);

                    // 维度配置可能不存在（旧新格式过渡），不存在就用默认值
                    if (root.has("dimensionDisplayConfig")) {
                        dimensionDisplayConfig = GSON.fromJson(root.get("dimensionDisplayConfig"), DimensionDisplayConfig.class);
                    } else {
                        dimensionDisplayConfig = new DimensionDisplayConfig();
                    }

                    // 背景配置可能不存在，不存在就用默认值
                    if (root.has("backgroundDisplayConfig")) {
                        backgroundDisplayConfig = GSON.fromJson(root.get("backgroundDisplayConfig"), BackgroundDisplayConfig.class);
                        fixBackgroundConfig();
                    } else {
                        backgroundDisplayConfig = new BackgroundDisplayConfig();
                    }

                    // 音效配置可能不存在，不存在就用默认值
                    if (root.has("soundDisplayConfig")) {
                        soundDisplayConfig = GSON.fromJson(root.get("soundDisplayConfig"), SoundDisplayConfig.class);
                    } else {
                        soundDisplayConfig = new SoundDisplayConfig();
                    }
                    
                    // 当前预设名可能不存在，不存在就用空字符串
                    if (root.has("currentPresetName")) {
                        currentPresetName = root.get("currentPresetName").getAsString();
                    }

                    // 缓存保留天数（默认 30，范围 3-60）
                    if (root.has("cacheTtlDays")) {
                        cacheTtlDays = root.get("cacheTtlDays").getAsInt();
                    }
                    // 上传字体保留天数（默认 3，范围 1-60）
                    if (root.has("uploadedFontTtlDays")) {
                        uploadedFontTtlDays = root.get("uploadedFontTtlDays").getAsInt();
                    }
                    // 领域服主可配限制（读取配置中的值；缺失则保持默认）
                    if (root.has("debugLog")) {
                        debugLog = root.get("debugLog").getAsBoolean();
                        com.example.darksoulsstylepatch.util.BbdLog.setDiagnostics(debugLog);
                    }
                    if (root.has("domainMaxPerPlayer")) domainMaxPerPlayer = root.get("domainMaxPerPlayer").getAsInt();
                    if (root.has("domainMaxEdgeLength")) domainMaxEdgeLength = root.get("domainMaxEdgeLength").getAsInt();
                    if (root.has("domainMaxBoxes")) domainMaxBoxes = root.get("domainMaxBoxes").getAsInt();
                    if (root.has("selectionMaxEdgeLength")) selectionMaxEdgeLength = root.get("selectionMaxEdgeLength").getAsInt();
                    if (root.has("selectionMaxBoxes")) selectionMaxBoxes = root.get("selectionMaxBoxes").getAsInt();
                    // 范围保护：数量/矩形数 1~1000，边长 1~1500（配错也不会把整个模组卡死）
                    domainMaxPerPlayer = Math.max(1, Math.min(1000, domainMaxPerPlayer));
                    domainMaxBoxes = Math.max(1, Math.min(1000, domainMaxBoxes));
                    domainMaxEdgeLength = Math.max(1, Math.min(1500, domainMaxEdgeLength));
                    selectionMaxBoxes = Math.max(1, Math.min(1000, selectionMaxBoxes));
                    selectionMaxEdgeLength = Math.max(1, Math.min(1500, selectionMaxEdgeLength));
                }
                else {
                    biomeDisplayConfig = GSON.fromJson(root, BiomeDisplayConfig.class);

                    // 迁移字体设置到公共fontConfig
                    if (biomeDisplayConfig.selectedFont != null) {
                        fontConfig.selectedFont = biomeDisplayConfig.selectedFont;
                        fontConfig.fontResolution = biomeDisplayConfig.fontResolution;
                    }

                    dimensionDisplayConfig = new DimensionDisplayConfig();
                    backgroundDisplayConfig = new BackgroundDisplayConfig();
                    soundDisplayConfig = new SoundDisplayConfig();

                    saveConfig();
                }

                if (fontConfig.selectedFont == null) {
                    fontConfig.selectedFont = "默认";
                    saveConfig();
                }
            } catch (Exception e) {
                // 扩到 Exception：编码不一致导致 JSON 解析异常时也要走"用默认配置"，
                // 而不是把异常抛到启动流程里让游戏崩掉。
                System.err.println("[BBD] 加载基础配置失败（将使用默认配置）：" + e.getMessage());
                biomeDisplayConfig = new BiomeDisplayConfig();
                dimensionDisplayConfig = new DimensionDisplayConfig();
                backgroundDisplayConfig = new BackgroundDisplayConfig();
                soundDisplayConfig = new SoundDisplayConfig();
                fontConfig = new FontConfig();
            }
        } else {
            saveConfig();
        }
        
        // 配置已加载 → 通知客户端刷新 HUD 缓存（回调，服务端为 null）
        if (onConfigChanged != null) onConfigChanged.run();

        // 缓存保留天数范围约束：3-60 天
        if (cacheTtlDays < 3) cacheTtlDays = 3;
        if (cacheTtlDays > 60) cacheTtlDays = 60;

        // 上传字体保留天数范围约束：1-60 天
        if (uploadedFontTtlDays < 1) uploadedFontTtlDays = 1;
        if (uploadedFontTtlDays > 60) uploadedFontTtlDays = 60;

        // 清洗历史遗留的乱码文本（旧格式迁移时用错编码写入的替换字符）
        sanitizeCorruptedText();

        if (currentPresetName.isEmpty()) {
            matchCurrentPreset();
        }
    }

    /**
     * 清洗配置里可能存在的乱码文本。
     *
     * 背景：早期"旧格式迁移"用 FileReader（平台默认编码）读 UTF-8 文件，
     * 可能把中文写成替换字符（如 "Ĭ��"）。这段数据一旦落盘就固定下来，
     * 每次启动只是读进来再原样写回去，不会自愈。
     *
     * 只认 U+FFFD（无法解码的替换字符）与控制字符 ——
     * 正常的字体名（中文/英文/数字/空格/括号/点）不会被误判。
     */
    private static void sanitizeCorruptedText() {
        boolean changed = false;

        if (looksCorrupted(fontConfig.selectedFont)) {
            fontConfig.selectedFont = "默认";
            changed = true;
        }
        if (looksCorrupted(biomeDisplayConfig.selectedFont)) {
            biomeDisplayConfig.selectedFont = "默认";
            changed = true;
        }
        if (looksCorrupted(dimensionDisplayConfig.selectedFont)) {
            dimensionDisplayConfig.selectedFont = "默认";
            changed = true;
        }
        if (dimensionDisplayConfig.customDimensionConfigs != null) {
            for (DimensionDisplayConfig.CustomDimensionConfig custom : dimensionDisplayConfig.customDimensionConfigs) {
                if (custom == null || custom.config == null) continue;
                if (looksCorrupted(custom.config.selectedFont)) {
                    custom.config.selectedFont = "默认";
                    changed = true;
                }
            }
        }

        if (changed) {
            System.err.println("[BBD] 检测到配置中含乱码文本（编码不一致的历史残留），已归零为\"默认\"并写回");
            saveConfig();
        }
    }

    /** 是否含无法解码的替换字符或控制字符（正常名称不会命中）。 */
    private static boolean looksCorrupted(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\uFFFD') return true;
            if (Character.isISOControl(c)) return true;
        }
        return false;
    }

    private static void matchCurrentPreset() {
        loadPresets();
        
        if (presets.isEmpty()) {
            return;
        }
        
        for (Map.Entry<String, PresetData> entry : presets.entrySet()) {
            PresetData preset = entry.getValue();
            if (preset.fontConfig != null && preset.biomeConfig != null && 
                preset.dimensionConfig != null && preset.backgroundConfig != null && 
                preset.soundConfig != null) {
                
                boolean match = true;
                
                if (!GSON.toJson(fontConfig).equals(GSON.toJson(preset.fontConfig))) match = false;
                if (!GSON.toJson(biomeDisplayConfig).equals(GSON.toJson(preset.biomeConfig))) match = false;
                if (!GSON.toJson(dimensionDisplayConfig).equals(GSON.toJson(preset.dimensionConfig))) match = false;
                if (!GSON.toJson(backgroundDisplayConfig).equals(GSON.toJson(preset.backgroundConfig))) match = false;
                if (!GSON.toJson(soundDisplayConfig).equals(GSON.toJson(preset.soundConfig))) match = false;
                
                if (match) {
                    currentPresetName = entry.getKey();
                    saveConfig();
                    break;
                }
            }
        }
    }

    // 保存基础配置（新格式：包含所有配置）
    public static void saveConfig() {
        try (java.io.Writer writer = TextFileIo.writer(BASE_CONFIG_FILE)) {
            // 包装成一个对象保存
            Map<String, Object> configWrapper = new HashMap<>();
            configWrapper.put("fontConfig", fontConfig);
            configWrapper.put("biomeDisplayConfig", biomeDisplayConfig);
            configWrapper.put("dimensionDisplayConfig", dimensionDisplayConfig);
            configWrapper.put("backgroundDisplayConfig", backgroundDisplayConfig);
            configWrapper.put("soundDisplayConfig", soundDisplayConfig);
            configWrapper.put("currentPresetName", currentPresetName);
            configWrapper.put("cacheTtlDays", cacheTtlDays);
            configWrapper.put("uploadedFontTtlDays", uploadedFontTtlDays);
            configWrapper.put("debugLog", debugLog);
            configWrapper.put("domainMaxPerPlayer", domainMaxPerPlayer);
            configWrapper.put("domainMaxEdgeLength", domainMaxEdgeLength);
            configWrapper.put("domainMaxBoxes", domainMaxBoxes);
            configWrapper.put("selectionMaxEdgeLength", selectionMaxEdgeLength);
            configWrapper.put("selectionMaxBoxes", selectionMaxBoxes);
            GSON.toJson(configWrapper, writer);
        } catch (IOException e) {
            System.err.println("[BBD] 保存基础配置失败：" + e.getMessage());
            e.printStackTrace();
        }
    }

    private static void fixBackgroundConfig() {
        if (backgroundDisplayConfig.biomeBackground == null) {
            backgroundDisplayConfig.biomeBackground = new BiomeBackgroundConfig();
        }
        if (backgroundDisplayConfig.defaultDimensionBackground == null) {
            backgroundDisplayConfig.defaultDimensionBackground = new DimensionBackgroundConfig();
        }
        if (backgroundDisplayConfig.customDimensionBackgrounds == null) {
            backgroundDisplayConfig.customDimensionBackgrounds = new ArrayList<>();
        }

        if ("默认".equals(backgroundDisplayConfig.biomeBackground.selectedImage)) {
            backgroundDisplayConfig.biomeBackground.selectedImage = "空";
        }
        if ("默认".equals(backgroundDisplayConfig.defaultDimensionBackground.selectedImage)) {
            backgroundDisplayConfig.defaultDimensionBackground.selectedImage = "空";
        }
        for (CustomDimensionBackground custom : backgroundDisplayConfig.customDimensionBackgrounds) {
            if (custom.config != null && "默认".equals(custom.config.selectedImage)) {
                custom.config.selectedImage = "空";
            }
        }
    }

    // 加载预设配置（从独立文件加载，兼容旧格式迁移）
    public static void loadPresets() {
        presets.clear();
        
        if (PRESETS_DIR == null) {
            return;
        }
        
        if (!PRESETS_DIR.exists()) {
            PRESETS_DIR.mkdirs();
        }
        
        File[] presetFiles = PRESETS_DIR.listFiles((dir, name) -> name.toLowerCase().endsWith(".json"));
        if (presetFiles != null && presetFiles.length > 0) {
            for (File file : presetFiles) {
                try (java.io.Reader reader = TextFileIo.reader(file)) {
                    String presetName = file.getName().substring(0, file.getName().lastIndexOf('.'));
                    PresetData preset = GSON.fromJson(reader, PresetData.class);
                    presets.put(presetName, preset);
                } catch (IOException e) {
                    System.err.println("[BBD] 加载预设文件失败：" + file.getName() + " - " + e.getMessage());
                }
            }
        } else if (!restrictPresetsActive) {
            // 新目录为空，尝试从旧 presets.json 文件迁移
            // （限制模式隔离目录不迁移：迁移会把常规预设带进限制目录，破坏隔离）
            migrateFromOldPresetsFile();
        }
        
        if (presets.isEmpty()) {
            savePresets();
        }
        // 版本号 +1：设置界面的预设下拉在下一次渲染时自动重建选项（限制模式切换目录后列表立即变化）
        presetsVersion++;
    }
    
    // 从旧 presets.json 文件迁移到新格式
    private static void migrateFromOldPresetsFile() {
        if (!PRESETS_FILE.exists()) {
            return;
        }
        
        try (java.io.Reader reader = TextFileIo.reader(PRESETS_FILE)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            
            boolean isNewFormat = false;
            if (root.size() > 0) {
                String firstKey = root.keySet().iterator().next();
                JsonObject firstValue = root.getAsJsonObject(firstKey);
                if (firstValue.has("biomeConfig")) {
                    isNewFormat = true;
                }
            }
            
            Map<String, PresetData> oldPresets;
            if (isNewFormat) {
                oldPresets = GSON.fromJson(root, new TypeToken<Map<String, PresetData>>() {}.getType());
            } else {
                Map<String, BiomeDisplayConfig> oldBiomePresets = GSON.fromJson(root, new TypeToken<Map<String, BiomeDisplayConfig>>() {}.getType());
                oldPresets = new HashMap<>();
                for (Map.Entry<String, BiomeDisplayConfig> entry : oldBiomePresets.entrySet()) {
                    PresetData newPreset = new PresetData();
                    newPreset.biomeConfig = entry.getValue();
                    newPreset.dimensionConfig = new DimensionDisplayConfig();
                    newPreset.backgroundConfig = new BackgroundDisplayConfig();
                    newPreset.soundConfig = new SoundDisplayConfig();
                    oldPresets.put(entry.getKey(), newPreset);
                }
            }
            
            for (Map.Entry<String, PresetData> entry : oldPresets.entrySet()) {
                presets.put(entry.getKey(), entry.getValue());
                savePresetToFile(entry.getKey(), entry.getValue());
            }
            
            PRESETS_FILE.delete();
            System.out.println("[BBD] 预设文件迁移完成，共迁移 " + oldPresets.size() + " 个预设");
        } catch (IOException e) {
            System.err.println("[BBD] 迁移预设文件失败：" + e.getMessage());
        }
    }

    // 保存预设配置（保留旧方法用于兼容）
    public static void savePresets() {
        for (Map.Entry<String, PresetData> entry : presets.entrySet()) {
            savePresetToFile(entry.getKey(), entry.getValue());
        }
    }

    // 保存单个预设到独立文件
    public static void savePresetToFile(String name, PresetData preset) {
        try {
            if (!PRESETS_DIR.exists()) {
                PRESETS_DIR.mkdirs();
            }
            File presetFile = new File(PRESETS_DIR, name + ".json");
            try (java.io.Writer writer = TextFileIo.writer(presetFile)) {
                GSON.toJson(preset, writer);
            }
        } catch (IOException e) {
            System.err.println("[BBD] 保存预设文件失败：" + name + " - " + e.getMessage());
            e.printStackTrace();
        }
    }

    // 获取下一个自动命名（预设1、预设2...）
    public static String getNextPresetName() {
        if (!PRESETS_DIR.exists()) {
            PRESETS_DIR.mkdirs();
            return "预设1";
        }
        
        File[] presetFiles = PRESETS_DIR.listFiles((dir, name) -> name.toLowerCase().endsWith(".json"));
        if (presetFiles == null || presetFiles.length == 0) {
            return "预设1";
        }
        
        int maxNum = 0;
        for (File file : presetFiles) {
            String fileName = file.getName().substring(0, file.getName().lastIndexOf('.'));
            if (fileName.startsWith("预设")) {
                try {
                    String numStr = fileName.substring(2);
                    int num = Integer.parseInt(numStr);
                    if (num > maxNum) {
                        maxNum = num;
                    }
                } catch (NumberFormatException e) {
                    // 不是纯数字结尾，跳过
                }
            }
        }
        
        return "预设" + (maxNum + 1);
    }

    private static PresetData createCurrentConfigPreset() {
        PresetData preset = new PresetData();
        preset.fontConfig = copyFontConfig(fontConfig);
        preset.biomeConfig = copyBiomeConfig(biomeDisplayConfig);
        preset.dimensionConfig = copyDimensionConfig(dimensionDisplayConfig);
        preset.backgroundConfig = copyBackgroundConfig(backgroundDisplayConfig);
        preset.soundConfig = copySoundConfig(soundDisplayConfig);
        preset.usedFiles = collectUsedFiles();
        return preset;
    }
    
    public static String saveNewPreset(String name) {
        try {
            String finalName = name;
            int suffix = 1;
            while (presets.containsKey(finalName) || new File(PRESETS_DIR, finalName + ".json").exists()) {
                finalName = name + "(" + suffix + ")";
                suffix++;
            }

            PresetData newPreset = createCurrentConfigPreset();
            presets.put(finalName, newPreset);
            savePresetToFile(finalName, newPreset);
            return finalName;
        } catch (Exception e) {
            System.err.println("[BBD] 保存新预设失败：" + e.getMessage());
            e.printStackTrace();
            return name;
        }
    }
    
    public static boolean overwritePreset(String name) {
        try {
            if (!presets.containsKey(name) && !new File(PRESETS_DIR, name + ".json").exists()) {
                return false;
            }

            PresetData preset = createCurrentConfigPreset();
            presets.put(name, preset);
            savePresetToFile(name, preset);
            return true;
        } catch (Exception e) {
            System.err.println("[BBD] 覆盖预设失败：" + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }
    
    // 收集所有配置中使用的自定义文件（用于导出预设）
    public static UsedFiles collectUsedFiles() {
        UsedFiles usedFiles = new UsedFiles();
        
        // 字体文件 - 全局字体配置
        if (!"默认".equals(fontConfig.selectedFont) && fontConfig.selectedFont != null) {
            usedFiles.fonts.add(fontConfig.selectedFont);
        }
        
        // 字体文件 - 群系显示配置
        if (!"默认".equals(biomeDisplayConfig.selectedFont) && biomeDisplayConfig.selectedFont != null) {
            usedFiles.fonts.add(biomeDisplayConfig.selectedFont);
        }
        
        // 字体文件 - 维度显示配置
        if (!"默认".equals(dimensionDisplayConfig.selectedFont) && dimensionDisplayConfig.selectedFont != null) {
            usedFiles.fonts.add(dimensionDisplayConfig.selectedFont);
        }
        
        // 字体文件 - 自定义维度配置
        if (dimensionDisplayConfig.customDimensionConfigs != null) {
            for (DimensionDisplayConfig.CustomDimensionConfig custom : dimensionDisplayConfig.customDimensionConfigs) {
                if (custom.config != null && !"默认".equals(custom.config.selectedFont) && custom.config.selectedFont != null) {
                    usedFiles.fonts.add(custom.config.selectedFont);
                }
            }
        }
        
        // 背景图片文件
        if (backgroundDisplayConfig.biomeBackground != null && 
            !"空".equals(backgroundDisplayConfig.biomeBackground.selectedImage) &&
            backgroundDisplayConfig.biomeBackground.selectedImage != null) {
            usedFiles.backgrounds.add(backgroundDisplayConfig.biomeBackground.selectedImage);
        }
        if (backgroundDisplayConfig.defaultDimensionBackground != null && 
            !"空".equals(backgroundDisplayConfig.defaultDimensionBackground.selectedImage) &&
            backgroundDisplayConfig.defaultDimensionBackground.selectedImage != null) {
            usedFiles.backgrounds.add(backgroundDisplayConfig.defaultDimensionBackground.selectedImage);
        }
        if (backgroundDisplayConfig.customDimensionBackgrounds != null) {
            for (CustomDimensionBackground custom : backgroundDisplayConfig.customDimensionBackgrounds) {
                if (custom.config != null && 
                    !"空".equals(custom.config.selectedImage) &&
                    custom.config.selectedImage != null) {
                    usedFiles.backgrounds.add(custom.config.selectedImage);
                }
            }
        }
        
        // 音效文件
        if (soundDisplayConfig.biomeSound != null && 
            !"无".equals(soundDisplayConfig.biomeSound.selectedSound) &&
            !"空".equals(soundDisplayConfig.biomeSound.selectedSound) &&
            soundDisplayConfig.biomeSound.selectedSound != null) {
            usedFiles.sounds.add(soundDisplayConfig.biomeSound.selectedSound);
        }
        if (soundDisplayConfig.dimensionSound != null && 
            !"无".equals(soundDisplayConfig.dimensionSound.selectedSound) &&
            !"空".equals(soundDisplayConfig.dimensionSound.selectedSound) &&
            soundDisplayConfig.dimensionSound.selectedSound != null) {
            usedFiles.sounds.add(soundDisplayConfig.dimensionSound.selectedSound);
        }
        if (soundDisplayConfig.customDimensionSounds != null) {
            for (CustomDimensionSound custom : soundDisplayConfig.customDimensionSounds) {
                if (custom.config != null && 
                    !"无".equals(custom.config.selectedSound) &&
                    !"空".equals(custom.config.selectedSound) &&
                    custom.config.selectedSound != null) {
                    usedFiles.sounds.add(custom.config.selectedSound);
                }
            }
        }
        
        return usedFiles;
    }

    // ========== 领域预设（与全局预设同目录，存群系参数，双向通用） ==========

    /**
     * 是否为领域预设：名字以"领域预设"开头（旧档）或以"（领域）"结尾（后缀式）。
     * 名称只是标记，玩家可随意改名（去掉/加上后缀都允许）；
     * 真正影响的是：领域模式下只有领域预设可被覆盖，全局预设会被拒绝覆盖。
     */
    public static boolean isDomainPresetName(String name) {
        if (name == null || name.isEmpty()) return false;
        return name.startsWith("领域预设") || name.endsWith("（领域）");
    }

    /** 若名字尚未带领域标识（不以前缀"领域预设"开头，也不以后缀"（领域）"结尾），则在末尾追加"（领域）"。 */
    public static String ensureDomainPresetSuffix(String name) {
        if (name == null || name.isEmpty()) return name;
        if (isDomainPresetName(name)) return name;
        return name + "（领域）";
    }

    /** 生成下一个领域预设名："领域预设N"（与全局预设同文件夹，数字排序）。 */
    public static String getNextDomainPresetName() {
        if (!PRESETS_DIR.exists()) {
            PRESETS_DIR.mkdirs();
            return "领域预设1";
        }
        File[] presetFiles = PRESETS_DIR.listFiles((dir, name) -> name.toLowerCase().endsWith(".json"));
        if (presetFiles == null || presetFiles.length == 0) {
            return "领域预设1";
        }
        int maxNum = 0;
        for (File file : presetFiles) {
            String fileName = file.getName().substring(0, file.getName().lastIndexOf('.'));
            if (fileName.startsWith("领域预设")) {
                try {
                    int num = Integer.parseInt(fileName.substring(4));
                    if (num > maxNum) maxNum = num;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return "领域预设" + (maxNum + 1);
    }

    /** 保存领域预设：保存字体/背景/音效三模块的群系通用参数（维度相关不保存，加载时用默认）。
     *  自动为名字追加"（领域）"后缀（若尚未带领域标识：以前缀"领域预设"开头或以后缀"（领域）"结尾）。 */
    public static String saveDomainPreset(String name, com.example.darksoulsstylepatch.domain.Domain domain) {
        try {
            String baseName = ensureDomainPresetSuffix(name);
            String finalName = baseName;
            int suffix = 1;
            while (presets.containsKey(finalName) || new File(PRESETS_DIR, finalName + ".json").exists()) {
                finalName = baseName + "(" + suffix + ")";
                suffix++;
            }
            PresetData preset = new PresetData();
            fillDomainPreset(preset, domain);
            presets.put(finalName, preset);
            savePresetToFile(finalName, preset);
            return finalName;
        } catch (Exception e) {
            System.err.println("[BBD] 保存领域预设失败：" + e.getMessage());
            e.printStackTrace();
            return name;
        }
    }

    /** 覆盖领域预设（仅允许覆盖领域预设，全局预设不可覆盖）。 */
    public static boolean overwriteDomainPreset(String name, com.example.darksoulsstylepatch.domain.Domain domain) {
        try {
            if (!isDomainPresetName(name)) {
                return false;
            }
            if (!presets.containsKey(name) && !new File(PRESETS_DIR, name + ".json").exists()) {
                return false;
            }
            PresetData preset = new PresetData();
            fillDomainPreset(preset, domain);
            presets.put(name, preset);
            savePresetToFile(name, preset);
            return true;
        } catch (Exception e) {
            System.err.println("[BBD] 覆盖领域预设失败：" + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    /** 加载领域预设：应用字体/背景/音效三模块的群系参数（全局预设也可用，仅取群系参数）。 */
    public static boolean loadDomainPreset(String name, com.example.darksoulsstylepatch.domain.Domain domain) {
        try {
            PresetData preset = presets.get(name);
            if (preset == null || domain == null) {
                return false;
            }
            boolean applied = false;
            if (preset.biomeConfig != null) {
                domain.textConfig = copyBiomeConfig(preset.biomeConfig);
                applied = true;
            }
            if (preset.backgroundConfig != null && preset.backgroundConfig.biomeBackground != null) {
                domain.backgroundConfig = copyBackgroundConfig(preset.backgroundConfig).biomeBackground;
                applied = true;
            }
            if (preset.soundConfig != null && preset.soundConfig.biomeSound != null) {
                domain.soundConfig = copySoundConfig(preset.soundConfig).biomeSound;
                applied = true;
            }
            if (!applied) {
                return false;
            }
            currentPresetName = name;
            return true;
        } catch (Exception e) {
            System.err.println("[BBD] 加载领域预设失败：" + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    /** 用领域三模块配置填充 PresetData（含 usedFiles 资源引用收集）。 */
    private static void fillDomainPreset(PresetData preset, com.example.darksoulsstylepatch.domain.Domain domain) {
        if (domain.textConfig != null) {
            preset.biomeConfig = copyBiomeConfig(domain.textConfig);
            if (!"默认".equals(preset.biomeConfig.selectedFont)
                    && preset.biomeConfig.selectedFont != null) {
                preset.usedFiles.fonts.add(preset.biomeConfig.selectedFont);
            }
        }
        if (domain.backgroundConfig != null) {
            ModConfig.BackgroundDisplayConfig bgContainer = new ModConfig.BackgroundDisplayConfig();
            bgContainer.biomeBackground = domain.backgroundConfig;
            preset.backgroundConfig = copyBackgroundConfig(bgContainer);
            if (preset.backgroundConfig.biomeBackground.selectedImage != null
                    && !preset.backgroundConfig.biomeBackground.selectedImage.isEmpty()
                    && !"空".equals(preset.backgroundConfig.biomeBackground.selectedImage)) {
                preset.usedFiles.backgrounds.add(preset.backgroundConfig.biomeBackground.selectedImage);
            }
        }
        if (domain.soundConfig != null) {
            ModConfig.SoundDisplayConfig soundContainer = new ModConfig.SoundDisplayConfig();
            soundContainer.biomeSound = domain.soundConfig;
            preset.soundConfig = copySoundConfig(soundContainer);
            if (preset.soundConfig.biomeSound.selectedSound != null
                    && !preset.soundConfig.biomeSound.selectedSound.isEmpty()
                    && !"无".equals(preset.soundConfig.biomeSound.selectedSound)) {
                preset.usedFiles.sounds.add(preset.soundConfig.biomeSound.selectedSound);
            }
        }
    }

    // 加载预设（加载所有模块配置）
    public static void loadPreset(String name) {
        try {
            PresetData preset = presets.get(name);
            if (preset != null) {
                currentPresetName = name;
                
                if (preset.fontConfig != null) {
                    fontConfig = copyFontConfig(preset.fontConfig);
                }
                if (preset.biomeConfig != null) {
                    biomeDisplayConfig = copyBiomeConfig(preset.biomeConfig);
                }
                if (preset.dimensionConfig != null) {
                    dimensionDisplayConfig = copyDimensionConfig(preset.dimensionConfig);
                }
                if (preset.backgroundConfig != null) {
                    backgroundDisplayConfig = copyBackgroundConfig(preset.backgroundConfig);
                }
                if (preset.soundConfig != null) {
                    soundDisplayConfig = copySoundConfig(preset.soundConfig);
                }
                
                saveConfig();

                // 标记配置变更 → 客户端刷新 HUD 缓存（回调，服务端为 null）
                if (onConfigChanged != null) onConfigChanged.run();

                // 切换预设后立即清理当前游戏中不存在的自定义维度，
                // 避免预设里携带的其他 mod 维度污染参数切换表（无需重启游戏）
                // → 回调，服务端为 null
                try {
                    if (onInvalidDimensionsClean != null) onInvalidDimensionsClean.run();
                } catch (Exception e) {
                    System.err.println("[BBD] 切预设后自定义维度清理失败：" + e.getMessage());
                    e.printStackTrace();
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 加载预设失败：" + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 重命名预设：同步修改内存 key、磁盘 .json（与对应 .zip）文件名。
     * 新名字与现有预设冲突时自动追加 (2)(3)… 直到唯一。
     * 若重命名的是当前预设，同步更新 currentPresetName。
     * 若旧名是领域预设，新名字未带领域标识则自动追加"（领域）"后缀以保持领域身份。
     * 返回最终使用的名字；失败返回 null。
     */
    public static String renamePreset(String oldName, String newName) {
        try {
            if (oldName == null || newName == null) return null;
            oldName = oldName.trim();
            newName = newName.trim();
            if (oldName.isEmpty() || newName.isEmpty() || !presets.containsKey(oldName)) return null;
            if (oldName.equals(newName)) return oldName;

            // 旧名是领域预设时，确保新名字保留领域标识
            String baseName = isDomainPresetName(oldName) ? ensureDomainPresetSuffix(newName) : newName;
            String finalName = baseName;
            int suffix = 1;
            while (presets.containsKey(finalName) || new File(PRESETS_DIR, finalName + ".json").exists()) {
                finalName = baseName + "(" + suffix + ")";
                suffix++;
            }

            PresetData data = presets.remove(oldName);
            presets.put(finalName, data);

            File oldJson = new File(PRESETS_DIR, oldName + ".json");
            File newJson = new File(PRESETS_DIR, finalName + ".json");
            if (oldJson.exists()) {
                oldJson.renameTo(newJson);
            } else {
                savePresetToFile(finalName, data);
            }

            File oldZip = new File(PRESETS_DIR, oldName + ".zip");
            if (oldZip.exists()) {
                oldZip.renameTo(new File(PRESETS_DIR, finalName + ".zip"));
            }

            if (oldName.equals(currentPresetName)) {
                currentPresetName = finalName;
                saveConfig();
            }
            return finalName;
        } catch (Exception e) {
            System.err.println("[BBD] 重命名预设失败：" + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }

    // 删除预设（删除独立文件和对应的ZIP）
    public static void deletePreset(String name) {
        try {
            presets.remove(name);
            
            File jsonFile = new File(PRESETS_DIR, name + ".json");
            if (jsonFile.exists()) {
                jsonFile.delete();
            }
            
            File zipFile = new File(PRESETS_DIR, name + ".zip");
            if (zipFile.exists()) {
                zipFile.delete();
            }
        } catch (Exception e) {
            System.err.println("[BBD] 删除预设失败：" + e.getMessage());
            e.printStackTrace();
        }
    }

    // 深拷贝群系配置
    public static BiomeDisplayConfig copyBiomeConfig(BiomeDisplayConfig src) {
        return GSON.fromJson(GSON.toJson(src), BiomeDisplayConfig.class);
    }

    // 深拷贝维度配置
    public static DimensionDisplayConfig copyDimensionConfig(DimensionDisplayConfig src) {
        return GSON.fromJson(GSON.toJson(src), DimensionDisplayConfig.class);
    }

    // 深拷贝背景配置
    public static BackgroundDisplayConfig copyBackgroundConfig(BackgroundDisplayConfig src) {
        return GSON.fromJson(GSON.toJson(src), BackgroundDisplayConfig.class);
    }

    // 深拷贝音效配置
    public static SoundDisplayConfig copySoundConfig(SoundDisplayConfig src) {
        return GSON.fromJson(GSON.toJson(src), SoundDisplayConfig.class);
    }
    
    // 深拷贝字体配置
    public static FontConfig copyFontConfig(FontConfig src) {
        return GSON.fromJson(GSON.toJson(src), FontConfig.class);
    }
    
    // 深拷贝预设数据
    public static PresetData copyPresetData(PresetData src) {
        return GSON.fromJson(GSON.toJson(src), PresetData.class);
    }

    // 兼容原有代码的copyConfig方法（避免其他地方调用报错）
    public static BiomeDisplayConfig copyConfig(BiomeDisplayConfig src) {
        return copyBiomeConfig(src);
    }

    // ========== 预设数据类（包含四个模块的配置） ==========
    public static class PresetData {
        public FontConfig fontConfig;
        public BiomeDisplayConfig biomeConfig;
        public DimensionDisplayConfig dimensionConfig;
        public BackgroundDisplayConfig backgroundConfig;
        public SoundDisplayConfig soundConfig;
        
        // 使用的自定义文件列表（记录文件名，不含扩展名）
        public UsedFiles usedFiles;

        public PresetData() {
            fontConfig = new FontConfig();
            biomeConfig = new BiomeDisplayConfig();
            dimensionConfig = new DimensionDisplayConfig();
            backgroundConfig = new BackgroundDisplayConfig();
            soundConfig = new SoundDisplayConfig();
            usedFiles = new UsedFiles();
        }
    }
    
    // 使用的文件列表类
    public static class UsedFiles {
        public List<String> fonts = new ArrayList<>();
        public List<String> backgrounds = new ArrayList<>();
        public List<String> sounds = new ArrayList<>();
    }

    // ========== 公共字体配置类 ==========
    public static class FontConfig {
        @SerializedName("selectedFont")
        public String selectedFont = "默认";
        public int fontResolution = 4;

        public FontConfig() {}
    }

    // ========== 群系显示配置类 ==========
    public static class BiomeDisplayConfig implements IDisplayConfig {
        // 基础位置（范围-500~500，0=屏幕中心）
        public int baseX = 0;
        public int baseY = 0;

        // 时间配置（单位：0.1秒）
        public int displayDelay = 0; // 0-50 → 0-5秒
        public int cooldown = 50; // 50-6000 → 5-600秒（最小5秒）

        // 显示冷却开关
        public boolean cooldownEnabled = false;

        // 字号/阴影
        public int fontSize = 50; // 0-1000
        public boolean shadowEnabled = true;
        public int shadowX = 1;
        public int shadowY = 1;
        public boolean softShadowEnabled = false;

        // 对齐方式
        public TextAlign textAlign = TextAlign.CENTER;

        // 描边
        public int outlineWidth = 0;

        // 字体配置
        public String selectedFont = "默认";
        public int fontResolution = 4;
        /** 引用字体文件的内容哈希（md5；保存领域时填充，用于按内容校验下载/缓存，空=未记录）。 */
        public String fontContentHash = "";
        /** 选中字体是否来自服务器资源库（true=资源库，false=本地文件；null=旧数据未记录，按资源库清单推断）。 */
        public Boolean selectedFontFromLibrary = null;
        /** 该字体引用的上传者 UUID（同名共存：A 与 B 各自的"仿宋"互不干扰；空=旧数据，按名字解析）。 */
        public String fontUploader = "";

        // 阶段配置
        public Stage fadeInStage = new Stage();
        public Stage stayStage = new Stage();
        public Stage fadeOutStage = new Stage();

        public BiomeDisplayConfig() {
            // 默认阶段配置
            stayStage.r = 255;
            stayStage.g = 255;
            stayStage.b = 255;
            stayStage.opacity = 100;
            stayStage.time = 60; // 6秒
            stayStage.x = 0;
            stayStage.y = 0;
            stayStage.scaleX = 100;
            stayStage.scaleY = 100;

            fadeInStage.r = 255;
            fadeInStage.g = 255;
            fadeInStage.b = 255;
            fadeInStage.opacity = 0;
            fadeInStage.time = 20; // 2秒
            fadeInStage.x = 0;
            fadeInStage.y = 0;
            fadeInStage.scaleX = 100;
            fadeInStage.scaleY = 100;

            fadeOutStage.r = 255;
            fadeOutStage.g = 255;
            fadeOutStage.b = 255;
            fadeOutStage.opacity = 0;
            fadeOutStage.time = 20; // 2秒
            fadeOutStage.x = 0;
            fadeOutStage.y = 0;
            fadeOutStage.scaleX = 100;
            fadeOutStage.scaleY = 100;
        }

        // 时间转换方法
        public int getDisplayDelayInTicks() {
            return Math.max(0, Math.min(displayDelay * 2, 100));
        }

        public long getDisplayDelayInMs() {
            return Math.max(0, Math.min(displayDelay * 100L, 5000L));
        }

        public int getCooldownInTicks() {
            return Math.max(100, Math.min(cooldown * 2, 12000));
        }

        public int getStageTimeInTicks(Stage stage) {
            return Math.max(0, Math.min(stage.time * 2, 600));
        }

        @Override public int getBaseX() { return baseX; }
        @Override public void setBaseX(int value) { baseX = value; }
        @Override public int getBaseY() { return baseY; }
        @Override public void setBaseY(int value) { baseY = value; }
        @Override public int getDisplayDelay() { return displayDelay; }
        @Override public void setDisplayDelay(int value) { displayDelay = value; }
        @Override public int getCooldown() { return cooldown; }
        @Override public void setCooldown(int value) { cooldown = value; }
        @Override public boolean isCooldownEnabled() { return cooldownEnabled; }
        @Override public void setCooldownEnabled(boolean value) { cooldownEnabled = value; }
        @Override public int getFontSize() { return fontSize; }
        @Override public void setFontSize(int value) { fontSize = value; }
        @Override public boolean isShadowEnabled() { return shadowEnabled; }
        @Override public void setShadowEnabled(boolean value) { shadowEnabled = value; }
        @Override public int getShadowX() { return shadowX; }
        @Override public void setShadowX(int value) { shadowX = value; }
        @Override public int getShadowY() { return shadowY; }
        @Override public void setShadowY(int value) { shadowY = value; }
        @Override public boolean isSoftShadowEnabled() { return softShadowEnabled; }
        @Override public void setSoftShadowEnabled(boolean value) { softShadowEnabled = value; }
        @Override public TextAlign getTextAlign() { return textAlign; }
        @Override public void setTextAlign(TextAlign value) { textAlign = value; }
        @Override public int getOutlineWidth() { return outlineWidth; }
        @Override public void setOutlineWidth(int value) { outlineWidth = value; }
        @Override public String getSelectedFont() { return selectedFont; }
        @Override public void setSelectedFont(String value) { selectedFont = value; }
        @Override public int getFontResolution() { return fontResolution; }
        @Override public void setFontResolution(int value) { fontResolution = value; }
        @Override public Stage getFadeInStage() { return fadeInStage; }
        @Override public Stage getStayStage() { return stayStage; }
        @Override public Stage getFadeOutStage() { return fadeOutStage; }
        @Override public boolean isSelectedFontFromLibrary() { return Boolean.TRUE.equals(selectedFontFromLibrary); }
        @Override public void setSelectedFontFromLibrary(boolean value) { selectedFontFromLibrary = value; }
    }

    // ========== 显示配置接口（统一群系和维度配置） ==========
    public interface IDisplayConfig {
        int getBaseX();
        void setBaseX(int value);
        int getBaseY();
        void setBaseY(int value);
        int getDisplayDelay();
        void setDisplayDelay(int value);
        int getCooldown();
        void setCooldown(int value);
        boolean isCooldownEnabled();
        void setCooldownEnabled(boolean value);
        int getFontSize();
        void setFontSize(int value);
        boolean isShadowEnabled();
        void setShadowEnabled(boolean value);
        int getShadowX();
        void setShadowX(int value);
        int getShadowY();
        void setShadowY(int value);
        boolean isSoftShadowEnabled();
        void setSoftShadowEnabled(boolean value);
        TextAlign getTextAlign();
        void setTextAlign(TextAlign value);
        int getOutlineWidth();
        void setOutlineWidth(int value);
        String getSelectedFont();
        void setSelectedFont(String value);
        int getFontResolution();
        void setFontResolution(int value);
        /** 选中字体是否来自服务器资源库（true=资源库，false=本地文件）；用于同名资源按来源区分。 */
        boolean isSelectedFontFromLibrary();
        void setSelectedFontFromLibrary(boolean value);
        Stage getFadeInStage();
        Stage getStayStage();
        Stage getFadeOutStage();
    }

    // ========== 维度显示配置类 ==========
    public static class DimensionDisplayConfig implements IDisplayConfig {
        // 基础位置
        public int baseX = 0;
        public int baseY = -50; // 默认在群系上面一点

        // 时间配置
        public int displayDelay = 0;
        public int cooldown = 50;
        public boolean cooldownEnabled = false;

        // 字号/阴影
        public int fontSize = 50;
        public boolean shadowEnabled = true;
        public int shadowX = 1;
        public int shadowY = 1;
        public boolean softShadowEnabled = false;

        // 对齐方式
        public TextAlign textAlign = TextAlign.CENTER;

        // 描边
        public int outlineWidth = 0;

        // 字体配置
        public String selectedFont = "默认";
        public int fontResolution = 4;
        /** 选中字体是否来自服务器资源库（true=资源库，false=本地文件）；同名时据此区分来源。 */
        public boolean selectedFontFromLibrary = false;
        /** 该字体引用的上传者 UUID（同名共存：A 与 B 各自的"仿宋"互不干扰；空=旧数据，按名字解析）。 */
        public String fontUploader = "";

        // 阶段配置
        public Stage fadeInStage = new Stage();
        public Stage stayStage = new Stage();
        public Stage fadeOutStage = new Stage();

        // 自定义维度配置列表
        public List<CustomDimensionConfig> customDimensionConfigs = new ArrayList<>();

        // 自定义维度配置内部类
        public static class CustomDimensionConfig {
            public String dimensionId;
            public DimensionDisplayConfig config;

            public CustomDimensionConfig() {}

            public CustomDimensionConfig(String dimensionId, DimensionDisplayConfig config) {
                this.dimensionId = dimensionId;
                this.config = config;
            }
        }

        public DimensionDisplayConfig() {
            // 默认阶段配置（和群系一样）
            stayStage.r = 255;
            stayStage.g = 255;
            stayStage.b = 255;
            stayStage.opacity = 100;
            stayStage.time = 60;
            stayStage.x = 0;
            stayStage.y = 0;
            stayStage.scaleX = 100;
            stayStage.scaleY = 100;

            fadeInStage.r = 255;
            fadeInStage.g = 255;
            fadeInStage.b = 255;
            fadeInStage.opacity = 0;
            fadeInStage.time = 20;
            fadeInStage.x = 0;
            fadeInStage.y = 0;
            fadeInStage.scaleX = 100;
            fadeInStage.scaleY = 100;

            fadeOutStage.r = 255;
            fadeOutStage.g = 255;
            fadeOutStage.b = 255;
            fadeOutStage.opacity = 0;
            fadeOutStage.time = 20;
            fadeOutStage.x = 0;
            fadeOutStage.y = 0;
            fadeOutStage.scaleX = 100;
            fadeOutStage.scaleY = 100;
        }

        // 时间转换方法（和群系一样）
        public int getDisplayDelayInTicks() {
            return Math.max(0, Math.min(displayDelay * 2, 100));
        }

        public long getDisplayDelayInMs() {
            return Math.max(0, Math.min(displayDelay * 100L, 5000L));
        }

        public int getCooldownInTicks() {
            return Math.max(100, Math.min(cooldown * 2, 12000));
        }

        public int getStageTimeInTicks(Stage stage) {
            return Math.max(0, Math.min(stage.time * 2, 600));
        }

        @Override public int getBaseX() { return baseX; }
        @Override public void setBaseX(int value) { baseX = value; }
        @Override public int getBaseY() { return baseY; }
        @Override public void setBaseY(int value) { baseY = value; }
        @Override public int getDisplayDelay() { return displayDelay; }
        @Override public void setDisplayDelay(int value) { displayDelay = value; }
        @Override public int getCooldown() { return cooldown; }
        @Override public void setCooldown(int value) { cooldown = value; }
        @Override public boolean isCooldownEnabled() { return cooldownEnabled; }
        @Override public void setCooldownEnabled(boolean value) { cooldownEnabled = value; }
        @Override public int getFontSize() { return fontSize; }
        @Override public void setFontSize(int value) { fontSize = value; }
        @Override public boolean isShadowEnabled() { return shadowEnabled; }
        @Override public void setShadowEnabled(boolean value) { shadowEnabled = value; }
        @Override public int getShadowX() { return shadowX; }
        @Override public void setShadowX(int value) { shadowX = value; }
        @Override public int getShadowY() { return shadowY; }
        @Override public void setShadowY(int value) { shadowY = value; }
        @Override public boolean isSoftShadowEnabled() { return softShadowEnabled; }
        @Override public void setSoftShadowEnabled(boolean value) { softShadowEnabled = value; }
        @Override public TextAlign getTextAlign() { return textAlign; }
        @Override public void setTextAlign(TextAlign value) { textAlign = value; }
        @Override public int getOutlineWidth() { return outlineWidth; }
        @Override public void setOutlineWidth(int value) { outlineWidth = value; }
        @Override public String getSelectedFont() { return selectedFont; }
        @Override public void setSelectedFont(String value) { selectedFont = value; }
        @Override public int getFontResolution() { return fontResolution; }
        @Override public void setFontResolution(int value) { fontResolution = value; }
        @Override public Stage getFadeInStage() { return fadeInStage; }
        @Override public Stage getStayStage() { return stayStage; }
        @Override public Stage getFadeOutStage() { return fadeOutStage; }
        @Override public boolean isSelectedFontFromLibrary() { return selectedFontFromLibrary; }
        @Override public void setSelectedFontFromLibrary(boolean value) { selectedFontFromLibrary = value; }
    }

    // ========== 背景显示配置类 ==========
    public static class BackgroundDisplayConfig {
        public BiomeBackgroundConfig biomeBackground = new BiomeBackgroundConfig();
        public DimensionBackgroundConfig defaultDimensionBackground = new DimensionBackgroundConfig();
        public List<CustomDimensionBackground> customDimensionBackgrounds = new ArrayList<>();
        
        public List<String> cachedDimensionIds = new ArrayList<>();
        public Map<String, String> dimensionIdToName = new HashMap<>();

        public BackgroundDisplayConfig() {}
    }

    public interface IBackgroundConfig {
        int getBaseX();
        void setBaseX(int value);
        int getBaseY();
        void setBaseY(int value);
        int getScaleX();
        void setScaleX(int value);
        int getScaleY();
        void setScaleY(int value);
        int getDisplayDelay();
        void setDisplayDelay(int value);
        boolean isCooldownEnabled();
        void setCooldownEnabled(boolean value);
        int getCooldown();
        void setCooldown(int value);
        String getSelectedImage();
        void setSelectedImage(String value);
        /** 选中图片是否来自服务器资源库（true=资源库，false=本地文件）；用于同名资源按来源区分。 */
        boolean isSelectedImageFromLibrary();
        void setSelectedImageFromLibrary(boolean value);
        Stage getFadeInStage();
        Stage getStayStage();
        Stage getFadeOutStage();
    }

    // 群系背景配置类
    public static class BiomeBackgroundConfig implements IBackgroundConfig {
        public int baseX = 0;
        public int baseY = 0;
        public int scaleX = 100;
        public int scaleY = 100;
        public int displayDelay = 0;
        public int cooldown = 50;
        public boolean cooldownEnabled = false;
        public String selectedImage = "空";
        /** 引用背景图片的内容哈希（md5；保存领域时填充，用于按内容校验下载/缓存，空=未记录）。 */
        public String imageContentHash = "";
        /** 选中图片是否来自服务器资源库（true=资源库，false=本地文件；null=旧数据未记录，按资源库清单推断）。 */
        public Boolean selectedImageFromLibrary = null;
        /** 该背景图引用的上传者 UUID（同名共存；空=旧数据，按名字解析）。 */
        public String imageUploader = "";
        public Stage fadeInStage = new Stage();
        public Stage stayStage = new Stage();
        public Stage fadeOutStage = new Stage();

        public BiomeBackgroundConfig() {
            stayStage.r = 255;
            stayStage.g = 255;
            stayStage.b = 255;
            stayStage.opacity = 100;
            stayStage.time = 60;
            stayStage.x = 0;
            stayStage.y = 0;
            stayStage.scaleX = 100;
            stayStage.scaleY = 100;

            fadeInStage.r = 255;
            fadeInStage.g = 255;
            fadeInStage.b = 255;
            fadeInStage.opacity = 0;
            fadeInStage.time = 20;
            fadeInStage.x = 0;
            fadeInStage.y = 0;
            fadeInStage.scaleX = 100;
            fadeInStage.scaleY = 100;

            fadeOutStage.r = 255;
            fadeOutStage.g = 255;
            fadeOutStage.b = 255;
            fadeOutStage.opacity = 0;
            fadeOutStage.time = 20;
            fadeOutStage.x = 0;
            fadeOutStage.y = 0;
            fadeOutStage.scaleX = 100;
            fadeOutStage.scaleY = 100;
        }

        public int getDisplayDelayInTicks() {
            return Math.max(0, Math.min(displayDelay * 2, 100));
        }

        public int getCooldownInTicks() {
            return Math.max(100, Math.min(cooldown * 2, 12000));
        }

        public int getStageTimeInTicks(Stage stage) {
            return Math.max(0, Math.min(stage.time * 2, 600));
        }

        @Override public int getBaseX() { return baseX; }
        @Override public void setBaseX(int value) { baseX = value; }
        @Override public int getBaseY() { return baseY; }
        @Override public void setBaseY(int value) { baseY = value; }
        @Override public int getScaleX() { return scaleX; }
        @Override public void setScaleX(int value) { scaleX = value; }
        @Override public int getScaleY() { return scaleY; }
        @Override public void setScaleY(int value) { scaleY = value; }
        @Override public int getDisplayDelay() { return displayDelay; }
        @Override public void setDisplayDelay(int value) { displayDelay = value; }
        @Override public boolean isCooldownEnabled() { return cooldownEnabled; }
        @Override public void setCooldownEnabled(boolean value) { cooldownEnabled = value; }
        @Override public int getCooldown() { return cooldown; }
        @Override public void setCooldown(int value) { cooldown = value; }
        @Override public String getSelectedImage() { return selectedImage; }
        @Override public void setSelectedImage(String value) { selectedImage = value; }
        @Override public Stage getFadeInStage() { return fadeInStage; }
        @Override public Stage getStayStage() { return stayStage; }
        @Override public Stage getFadeOutStage() { return fadeOutStage; }
        @Override public boolean isSelectedImageFromLibrary() { return Boolean.TRUE.equals(selectedImageFromLibrary); }
        @Override public void setSelectedImageFromLibrary(boolean value) { selectedImageFromLibrary = value; }
    }

    // 维度背景配置类
    public static class DimensionBackgroundConfig implements IBackgroundConfig {
        public int baseX = 0;
        public int baseY = -50;
        public int scaleX = 100;
        public int scaleY = 100;
        public int displayDelay = 0;
        public int cooldown = 50;
        public boolean cooldownEnabled = false;
        public String selectedImage = "空";
        /** 选中图片是否来自服务器资源库（true=资源库，false=本地文件）；同名时据此区分来源。 */
        public boolean selectedImageFromLibrary = false;
        /** 该背景图引用的上传者 UUID（同名共存；空=旧数据，按名字解析）。 */
        public String imageUploader = "";
        public Stage fadeInStage = new Stage();
        public Stage stayStage = new Stage();
        public Stage fadeOutStage = new Stage();

        public DimensionBackgroundConfig() {
            stayStage.r = 255;
            stayStage.g = 255;
            stayStage.b = 255;
            stayStage.opacity = 100;
            stayStage.time = 60;
            stayStage.x = 0;
            stayStage.y = 0;
            stayStage.scaleX = 100;
            stayStage.scaleY = 100;

            fadeInStage.r = 255;
            fadeInStage.g = 255;
            fadeInStage.b = 255;
            fadeInStage.opacity = 0;
            fadeInStage.time = 20;
            fadeInStage.x = 0;
            fadeInStage.y = 0;
            fadeInStage.scaleX = 100;
            fadeInStage.scaleY = 100;

            fadeOutStage.r = 255;
            fadeOutStage.g = 255;
            fadeOutStage.b = 255;
            fadeOutStage.opacity = 0;
            fadeOutStage.time = 20;
            fadeOutStage.x = 0;
            fadeOutStage.y = 0;
            fadeOutStage.scaleX = 100;
            fadeOutStage.scaleY = 100;
        }

        public int getDisplayDelayInTicks() {
            return Math.max(0, Math.min(displayDelay * 2, 100));
        }

        public int getCooldownInTicks() {
            return Math.max(100, Math.min(cooldown * 2, 12000));
        }

        public int getStageTimeInTicks(Stage stage) {
            return Math.max(0, Math.min(stage.time * 2, 600));
        }

        @Override public int getBaseX() { return baseX; }
        @Override public void setBaseX(int value) { baseX = value; }
        @Override public int getBaseY() { return baseY; }
        @Override public void setBaseY(int value) { baseY = value; }
        @Override public int getScaleX() { return scaleX; }
        @Override public void setScaleX(int value) { scaleX = value; }
        @Override public int getScaleY() { return scaleY; }
        @Override public void setScaleY(int value) { scaleY = value; }
        @Override public int getDisplayDelay() { return displayDelay; }
        @Override public void setDisplayDelay(int value) { displayDelay = value; }
        @Override public boolean isCooldownEnabled() { return cooldownEnabled; }
        @Override public void setCooldownEnabled(boolean value) { cooldownEnabled = value; }
        @Override public int getCooldown() { return cooldown; }
        @Override public void setCooldown(int value) { cooldown = value; }
        @Override public String getSelectedImage() { return selectedImage; }
        @Override public void setSelectedImage(String value) { selectedImage = value; }
        @Override public Stage getFadeInStage() { return fadeInStage; }
        @Override public Stage getStayStage() { return stayStage; }
        @Override public Stage getFadeOutStage() { return fadeOutStage; }
        @Override public boolean isSelectedImageFromLibrary() { return selectedImageFromLibrary; }
        @Override public void setSelectedImageFromLibrary(boolean value) { selectedImageFromLibrary = value; }
    }

    // 自定义维度背景配置类
    public static class CustomDimensionBackground {
        public String dimensionId;
        public DimensionBackgroundConfig config;

        public CustomDimensionBackground() {}

        public CustomDimensionBackground(String dimensionId, DimensionBackgroundConfig config) {
            this.dimensionId = dimensionId;
            this.config = config;
        }
    }

    // ========== 音效配置类 ==========
    public static class SoundDisplayConfig {
        public BiomeSoundConfig biomeSound = new BiomeSoundConfig();
        public DimensionSoundConfig dimensionSound = new DimensionSoundConfig();
        public List<CustomDimensionSound> customDimensionSounds = new ArrayList<>();

        public SoundDisplayConfig() {}
    }

    // 群系音效配置类
    public static class BiomeSoundConfig {
        public int cooldown = 50;
        public boolean cooldownEnabled = false;
        public int delay = 0;
        public int volume = 100;
        public String selectedSound = "";
        /** 引用音效文件的内容哈希（md5；保存领域时填充，用于按内容校验下载/缓存，空=未记录）。 */
        public String soundContentHash = "";
        /** 选中音效是否来自服务器资源库（true=资源库，false=本地文件；null=旧数据未记录，按资源库清单推断）。 */
        public Boolean selectedSoundFromLibrary = null;
        /** 该音效引用的上传者 UUID（同名共存；空=旧数据，按名字解析）。 */
        public String soundUploader = "";

        public BiomeSoundConfig() {}

        public long getDisplayDelayInMs() {
            return Math.max(0, (long)delay * 100L);
        }

        public int getCooldownInTicks() {
            return Math.max(0, Math.min(cooldown * 2, 360000));
        }
    }

    // 维度音效配置类
    public static class DimensionSoundConfig {
        public int cooldown = 50;
        public boolean cooldownEnabled = false;
        public int delay = 0;
        public int volume = 100;
        public String selectedSound = "";
        /** 选中音效是否来自服务器资源库（true=资源库，false=本地文件）；同名时据此区分来源。 */
        public boolean selectedSoundFromLibrary = false;
        /** 该音效引用的上传者 UUID（同名共存；空=旧数据，按名字解析）。 */
        public String soundUploader = "";

        public DimensionSoundConfig() {}

        public long getDisplayDelayInMs() {
            return Math.max(0, (long)delay * 100L);
        }

        public int getCooldownInTicks() {
            return Math.max(0, Math.min(cooldown * 2, 360000));
        }
    }

    // 自定义维度音效配置类
    public static class CustomDimensionSound {
        public String dimensionId;
        public DimensionSoundConfig config;

        public CustomDimensionSound() {}

        public CustomDimensionSound(String dimensionId, DimensionSoundConfig config) {
            this.dimensionId = dimensionId;
            this.config = config;
        }
    }

    // 阶段配置类（通用，所有模块都用）
    public static class Stage {
        public int x = 0;
        public int y = 0;
        public int r = 255;
        public int g = 255;
        public int b = 255;
        public int opacity = 100;
        public int time = 60;
        public int scaleX = 100;
        public int scaleY = 100;
        public boolean shadow = true;
    }

    // 兼容原有代码的字段（避免其他地方调用报错）
    public static int alpha = 255;
    public static int posX = 0;
    public static int posY = 0;
    public static float scale = 1.0f;
    public static Stage fadeIn = new Stage();
    public static Stage stay = new Stage();
    public static Stage fadeOut = new Stage();
    public static int cooldown = 50;
    public static int displayDelay = 0;
    public static boolean shadowEnabled = true;
    public static int shadowX = 1;
    public static int shadowY = 1;
    public static String fontName = "默认";

    // 适配Minecraft运行目录获取
    public static class MinecraftClientRunDir {
        public static File getRunDir() {
            // ⚠️ 不能用 Class.forName("net.minecraft.client.MinecraftClient") 反射：
            //    字符串常量不会被 Loom 重映射成中间名（net.minecraft.class_310），
            //    开发环境能成功、正式环境必然 ClassNotFoundException（日志里刷"获取运行目录失败"）。
            //    FabricLoader 是加载器 API，main 源集可以直接用：
            //    客户端 = 游戏目录，专用服务器 = 服务端根目录，两端都对。
            return net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().toFile();
        }
    }
}

