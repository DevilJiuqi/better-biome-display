package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.config.ModConfig;
import com.example.darksoulsstylepatch.config.PresetManager;
import com.example.darksoulsstylepatch.util.FolderOpener;

import java.util.UUID;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.CyclingButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.widget.TextWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix3x2f;
import java.awt.Desktop;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SoundSettingsScreen extends Screen {
    private final List<Element> allWidgets = new ArrayList<>();
    private boolean isInterfaceHidden = false;
    private boolean isPreviewHudVisible = true;

    private final Map<String, String> dimensionNameToId = new HashMap<>();

    private final ModConfig.SoundDisplayConfig config = ModConfig.soundDisplayConfig;
    // 领域模式：编辑领域音效参数而非全局音效配置
    private boolean domainMode = false;
    private com.example.darksoulsstylepatch.domain.Domain domain = null;
    private ModConfig.SoundDisplayConfig originalConfig;
    private ModConfig.BiomeDisplayConfig originalBiomeConfig;
    private ModConfig.DimensionDisplayConfig originalDimensionConfig;
    private ModConfig.BackgroundDisplayConfig originalBackgroundConfig;
    private ModConfig.FontConfig originalFontConfig;

    /** 参数尚未下载时的占位对象（避免 NPE；这里的修改不会写回领域）。 */
    private ModConfig.BiomeSoundConfig pendingSnd;

    /** 返回当前模式下的音效参数（领域模式返回领域音效快照，否则返回全局群系音效）。 */
    private ModConfig.BiomeSoundConfig getSnd() {
        if (!domainMode) return config.biomeSound;
        // 按需加载下领域可能只有摘要（soundConfig 为 null）→ 用占位对象兜底，避免 NPE
        if (domain != null && domain.soundConfig != null) return domain.soundConfig;
        if (pendingSnd == null) pendingSnd = new ModConfig.BiomeSoundConfig();
        return pendingSnd;
    }

    private static final int WIDGET_WIDTH = 68;
    private static final int WIDGET_HEIGHT = 14;
    private static final int SMALL_BTN_WIDTH = 40;
    private static final int SPACING = 2;
    private static final int TEXT_FIELD_WIDTH = 44;
    private static final int DROPDOWN_WIDTH = 74;
    private static final int SECTION_SPACING = 15;

    private int screenCenterX;
    private int screenCenterY;

    private ButtonWidget hideBtn;
    private ButtonWidget previewBtn;
    private ButtonWidget addDimensionBtn;
    private ButtonWidget deleteDimensionBtn;
    private ButtonWidget previewSoundBtn;

    private ButtonWidget moduleHelpBtn;
    private ButtonWidget presetHelpBtn;
    private ButtonWidget helpBtn;
    private ButtonWidget openFolderBtn;

    private ScrollableDropdownWidget moduleDropdown;
    private ScrollableDropdownWidget soundDropdown;
    private ScrollableDropdownWidget presetDropdown;
    private ScrollableDropdownWidget domainDropdown;
    /** 音效下拉中"资源库分组"的项数（上组标★用；随清单刷新而更新）。 */
    private int librarySoundCount = 0;

    // 预设导入 / 导出按钮（限制模式下禁用：预设可能引用本地文件，导出/导入后不可用）
    private ButtonWidget exportPresetBtn;
    private ButtonWidget importPresetBtn;

    /** 限制模式：禁用预设导入/导出按钮（每帧同步，隐藏界面再显示后也能恢复正确状态）。 */
    private void updateRestrictPresetButtons() {
        boolean allowed = !ModConfig.isRestrictPresetsActive();
        if (exportPresetBtn != null) exportPresetBtn.active = allowed;
        if (importPresetBtn != null) importPresetBtn.active = allowed;

        // 预设目录切换（常规 ↔ 限制模式）：只清空"预设选择框"的显示，
        // 当前正在使用的字体/背景/音效参数保持不变（下拉列表已随预设版本号刷新为新目录内容）
        if (ModConfig.consumePresetSelectionClearPending() && presetDropdown != null) {
            presetDropdown.setMessage(Text.translatable("better-biome-display.select_preset"));
        }
    }

    

    private TextFieldWidget cooldownInput;
    private PreciseSliderWidget delayInput;

    private PreciseSliderWidget volumeSlider;

    // 顶部模块按钮引用（用于状态判断，避免依赖按钮文字）
    private ButtonWidget moduleFontBtn;
    private ButtonWidget moduleBackgroundBtn;
    private ButtonWidget moduleSoundBtn;

    private Text fixedBiomeName = Text.translatable("better-biome-display.unknown_biome");
    private Text fixedDimensionName = Text.translatable("better-biome-display.unknown_dimension");

    private static final Matrix3x2f tempMatrix = new Matrix3x2f();
    private static final Matrix3x2f shadowMatrix = new Matrix3x2f();
    private static final Matrix3x2f softShadowMatrix = new Matrix3x2f();

    private boolean isBiomeModule = true;
    private String selectedDimensionId = "";

    /** 打开界面时领域音效参数的 JSON 快照："没改动就不保存"，避免把别人领域的音效整体覆盖。 */
    private String originalDomainSndJson;

    private String tooltipText = "";
    private int tooltipX = 0;
    private int tooltipY = 0;
    private boolean showTooltip = false;
    private boolean isTopHelpBtn = false;

    public SoundSettingsScreen() {
        this(null, false);
    }

    /** 领域模式构造器：编辑领域音效参数而非全局音效配置。
     *  进入时默认开启"参数切换表"中第一个领域（自己创建 → 被授权 → 无权限的排序）。 */
    public SoundSettingsScreen(com.example.darksoulsstylepatch.domain.Domain domain) {
        this(domain, false);
    }

    /** 领域模式构造器。keepSelectedDomain=true：保留传入的领域，不自动跳到第一个（仅顶部模块切换用）。 */
    public SoundSettingsScreen(com.example.darksoulsstylepatch.domain.Domain domain, boolean keepSelectedDomain) {
        super(Text.translatable("better-biome-display.title.sound"));
        this.domainMode = domain != null;
        // 默认开启参数切换表第一个领域（原设计）；切模块时保留当前领域，不跳回第一个。
        if (this.domainMode && !keepSelectedDomain) {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            java.util.UUID playerId = mc.player != null ? mc.player.getUuid() : null;
            java.util.List<com.example.darksoulsstylepatch.domain.Domain> displayList =
                    com.example.darksoulsstylepatch.domain.client.DomainManager.getDisplayList(playerId);
            this.domain = (displayList != null && !displayList.isEmpty()) ? displayList.get(0) : domain;
        } else {
            this.domain = domain;
        }
        // 跨模块共享编辑会话：切模块复用快照，重新打开则新拍
        if (this.domainMode && this.domain != null) {
            SettingsEditSession.ensureDomainSession(this.domain);
        } else if (!this.domainMode) {
            SettingsEditSession.ensureGlobalSession();
        }
        // 领域模式：记下音效参数快照（JSON 字符串），关闭时对比"有没有改动"
        if (this.domainMode && this.domain != null && this.domain.soundConfig != null) {
            try {
                this.originalDomainSndJson = new com.google.gson.Gson().toJson(this.domain.soundConfig);
            } catch (Exception ignored) {
            }
        }
        this.originalConfig = ModConfig.copySoundConfig(config);
        this.originalBiomeConfig = ModConfig.copyBiomeConfig(ModConfig.biomeDisplayConfig);
        this.originalDimensionConfig = ModConfig.copyDimensionConfig(ModConfig.dimensionDisplayConfig);
        this.originalBackgroundConfig = ModConfig.copyBackgroundConfig(ModConfig.backgroundDisplayConfig);
        this.originalFontConfig = copyFontConfig(ModConfig.fontConfig);
        ModConfig.currentGlobalStage = ModConfig.StageEditor.STAY;
        ModConfig.currentGlobalModule = ModConfig.ModuleEditor.SOUND;
        fixedBiomeName = getCurrentBiomeText();
        fixedDimensionName = getCurrentDimensionText();
        HudRenderer.isInSettingsScreen = true;
    }

    private static ModConfig.FontConfig copyFontConfig(ModConfig.FontConfig src) {
        ModConfig.FontConfig copy = new ModConfig.FontConfig();
        copy.selectedFont = src.selectedFont;
        copy.fontResolution = src.fontResolution;
        return copy;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
    }

    @Override
    protected void init() {
        // 设置界面/切换模块时保持隐藏标记：旧界面 removed() 会清 false，新界面 init() 必须重新置 true
        HudRenderer.isInSettingsScreen = true;
        super.init();
        screenCenterX = this.width / 2;
        screenCenterY = this.height / 2;
        allWidgets.clear();

        addModuleButtons(20, 10);
        addControlButtons(this.width - 100, 10);
        if (!domainMode) {
            // 全局模式：群系/维度音效切换表
            addModuleSelector(20, 40);
        } else {
            // 领域模式：用下拉框切换要编辑的领域
            addDomainSelector(20, 40);
        }
        addSoundSettings(this.width / 2 - 80, 40);
        // 预设系统：全局/领域模式都显示（含预设管理 + 自定义音效选择）
        addPresetControls(this.width - 160, 40);
        addBottomButtons(this.width - 150, this.height - 30);
        addHelpButton(this.width - 24, this.height - 50);

        updateDimensionButtonStates();
        updateWidgetActivation();
    }

    private void updateWidgetActivation() {
        // 音效播放冷却：只有群系模块可编辑，总维度/各维度均灰色不可互动
        if (cooldownInput != null) {
            boolean cooldownBlocked = !isBiomeModule;
            cooldownInput.active = !cooldownBlocked;
            cooldownInput.setEditable(!cooldownBlocked);
        }
        boolean shouldDisable = !isBiomeModule && !selectedDimensionId.isEmpty() && !hasCustomDimensionConfig(selectedDimensionId);

        if (!shouldDisable) {
            return;
        }

        for (var child : children()) {
            if (child instanceof ClickableWidget) {
                ClickableWidget clickable = (ClickableWidget) child;

                // 永久不禁用的控件：下拉框(切换模块/预设)、添加/删除、三个"?"帮助按钮
                if (child == moduleDropdown || child == addDimensionBtn || child == deleteDimensionBtn ||
                    child == moduleHelpBtn || child == presetHelpBtn || child == helpBtn) {
                    continue;
                }

                String message = clickable.getMessage().getString();
                // 永久不禁用的控件：取消/确认、字体/背景/音效 Tab、隐藏界面/显示界面、预览动画、其他预设相关
                if ("取消".equals(message) || "确认".equals(message) ||
                    "字体".equals(message) || "背景".equals(message) || "音效".equals(message) ||
                    "隐藏界面".equals(message) || "显示界面".equals(message) || "预览动画".equals(message) ||
                    "保存".equals(message) || "删除".equals(message) ||
                    "打开文件夹".equals(message) || "预览音效和动画".equals(message)) {
                    continue;
                }

                clickable.active = false;
            }
        }
    }

    private void addModuleButtons(int startX, int y) {
        moduleFontBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.biome"), b -> switchGlobalModule(ModConfig.ModuleEditor.BIOME))
                .dimensions(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(moduleFontBtn);
        allWidgets.add(moduleFontBtn);

        moduleBackgroundBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.background"), b -> switchGlobalModule(ModConfig.ModuleEditor.BACKGROUND))
                .dimensions(startX + WIDGET_WIDTH + SPACING, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(moduleBackgroundBtn);
        allWidgets.add(moduleBackgroundBtn);

        moduleSoundBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.sound"), b -> switchGlobalModule(ModConfig.ModuleEditor.SOUND))
                .dimensions(startX + (WIDGET_WIDTH + SPACING) * 2, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(moduleSoundBtn);
        allWidgets.add(moduleSoundBtn);

        for (Element e : children()) {
            if (e instanceof ButtonWidget btn) {
                if ((ModConfig.currentGlobalModule == ModConfig.ModuleEditor.BIOME && btn == moduleFontBtn) ||
                        (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.BACKGROUND && btn == moduleBackgroundBtn) ||
                        (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.SOUND && btn == moduleSoundBtn)) {
                    btn.active = false;
                    break;
                }
            }
        }
    }

    private void addControlButtons(int startX, int y) {
        this.presetHelpBtn = ButtonWidget.builder(Text.literal("?"), b -> {}).dimensions(startX - 18, y, 16, WIDGET_HEIGHT).build();
        addDrawableChild(this.presetHelpBtn);
        allWidgets.add(this.presetHelpBtn);

        this.moduleHelpBtn = ButtonWidget.builder(Text.literal("?"), b -> {}).dimensions(startX - 36, y, 16, WIDGET_HEIGHT).build();
        addDrawableChild(this.moduleHelpBtn);
        allWidgets.add(this.moduleHelpBtn);

        hideBtn = ButtonWidget.builder(Text.translatable("better-biome-display.hide_hud"), b -> {
            isInterfaceHidden = !isInterfaceHidden;
            if (!isInterfaceHidden) {
                HudRenderer.stopPreviewAnimation();
                isPreviewHudVisible = true;
                setAllWidgetsEnabled(true);
            } else {
                setAllWidgetsEnabled(false);
            }
            b.setMessage(Text.translatable(isInterfaceHidden ? "better-biome-display.show_hud" : "better-biome-display.hide_hud"));
        }).dimensions(startX, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(hideBtn);
        allWidgets.add(hideBtn);

        previewBtn = ButtonWidget.builder(Text.translatable("better-biome-display.preview_animation"), b -> {
            isInterfaceHidden = true;
            isPreviewHudVisible = false;
            setAllWidgetsEnabled(false);
            if (domainMode && domain != null) {
                // 领域模式：预览当前领域的 HUD 动画
                HudRenderer.startPreviewAnimation(() -> {
                    isInterfaceHidden = false;
                    isPreviewHudVisible = true;
                    setAllWidgetsEnabled(true);
                    hideBtn.setMessage(Text.translatable("better-biome-display.hide_hud"));
                }, domain);
            } else {
                ModConfig.syncToGlobal();
                HudRenderer.startPreviewAnimation(() -> {
                    isInterfaceHidden = false;
                    isPreviewHudVisible = true;
                    setAllWidgetsEnabled(true);
                    hideBtn.setMessage(Text.translatable("better-biome-display.hide_hud"));
                });
            }
            hideBtn.setMessage(Text.translatable("better-biome-display.show_hud"));
        }).dimensions(startX + SMALL_BTN_WIDTH + SPACING, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(previewBtn);
        allWidgets.add(previewBtn);
    }

    private void setAllWidgetsEnabled(boolean enabled) {
        for (Element element : allWidgets) {
            if (element instanceof ClickableWidget widget) {
                widget.active = enabled;
            }
        }
        hideBtn.active = true;
        previewBtn.active = true;
        if (enabled) {
            refreshModuleButtonsActive();
            updateDimensionButtonStates();
            // 修复：显示界面时根据当前维度是否独立配置，恢复正确的按钮启用状态
            updateWidgetActivation();
            // 再次刷新添加/删除按钮状态，防止被其他流程覆盖
            updateDimensionButtonStates();
        }
    }

    private void refreshModuleButtonsActive() {
        for (Element e : allWidgets) {
            if (e instanceof ButtonWidget btn) {
                if (btn == moduleFontBtn || btn == moduleBackgroundBtn || btn == moduleSoundBtn) {
                    btn.active = true;
                    if ((ModConfig.currentGlobalModule == ModConfig.ModuleEditor.BIOME && btn == moduleFontBtn) ||
                            (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.BACKGROUND && btn == moduleBackgroundBtn) ||
                            (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.SOUND && btn == moduleSoundBtn)) {
                        btn.active = false;
                    }
                }
            }
        }
    }

    private void addModuleSelector(int startX, int y) {
        List<String> moduleOptions = buildDimensionOptions();

        String currentSelection;
        if (isBiomeModule) {
            currentSelection = "群系";
        } else if (!selectedDimensionId.isEmpty()) {
            currentSelection = selectedDimensionId;
        } else {
            currentSelection = "总维度";
        }

        moduleDropdown = new ScrollableDropdownWidget(startX, y, DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Text.literal(getDimensionDisplayName(currentSelection)), moduleOptions, option -> {
            if (option.equals("群系")) {
                isBiomeModule = true;
                selectedDimensionId = "";
            } else if (option.equals("总维度")) {
                isBiomeModule = false;
                selectedDimensionId = "";
            } else {
                isBiomeModule = false;
                selectedDimensionId = option;
            }
            refreshAllWidgets();
            isPreviewHudVisible = true;
        }, option -> !option.equals("群系") && !option.equals("总维度") && hasCustomDimensionConfig(option),
        this::getDimensionDisplayName);
        addDrawableChild(moduleDropdown);
        allWidgets.add(moduleDropdown);

        addDimensionBtn = ButtonWidget.builder(Text.translatable("better-biome-display.button.add"), b -> {
            addCustomDimension();
            refreshAllWidgets();
            isPreviewHudVisible = true;
        }).dimensions(startX + DROPDOWN_WIDTH + SPACING, y, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(addDimensionBtn);
        allWidgets.add(addDimensionBtn);

        deleteDimensionBtn = ButtonWidget.builder(Text.translatable("better-biome-display.button.delete"), b -> {
            deleteCustomDimension();
            refreshAllWidgets();
            isPreviewHudVisible = true;
        }).dimensions(startX + DROPDOWN_WIDTH + SPACING, y + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(deleteDimensionBtn);
        allWidgets.add(deleteDimensionBtn);
    }

    private void updateDimensionButtonStates() {
        // init() 早期就会调用本方法，此时按钮可能还没创建 → 必须判空，否则点"音效"页会直接崩
        if (addDimensionBtn == null || deleteDimensionBtn == null) return;
        if (isBiomeModule || selectedDimensionId.isEmpty()) {
            addDimensionBtn.active = false;
            deleteDimensionBtn.active = false;
        } else {
            boolean hasCustomDimension = hasCustomDimensionConfig(selectedDimensionId);
            addDimensionBtn.active = !hasCustomDimension;
            deleteDimensionBtn.active = hasCustomDimension;
        }
    }

    private List<String> buildDimensionOptions() {
        List<String> options = new ArrayList<>();
        options.add("群系");
        options.add("总维度");

        List<String> dimensionIds = new ArrayList<>(ModConfig.backgroundDisplayConfig.cachedDimensionIds);

        java.text.Collator collator = java.text.Collator.getInstance(java.util.Locale.CHINA);

        List<String> overworldList = new ArrayList<>();
        List<String> theEndList = new ArrayList<>();
        List<String> theNetherList = new ArrayList<>();
        List<String> chineseDimensions = new ArrayList<>();
        List<String> englishDimensions = new ArrayList<>();
        
        overworldList.add("minecraft:overworld");
        theEndList.add("minecraft:the_end");
        theNetherList.add("minecraft:the_nether");

        for (String dimId : dimensionIds) {
            if (dimId.contains("_caves") || dimId.contains("_surface")) {
                continue;
            }

            if ("minecraft:overworld".equals(dimId) ||
                "minecraft:the_nether".equals(dimId) ||
                "minecraft:the_end".equals(dimId)) {
                continue;
            }

            String displayName = getDimensionDisplayName(dimId);

            if (containsChinese(displayName)) {
                chineseDimensions.add(dimId);
            } else {
                englishDimensions.add(dimId);
            }
        }

        chineseDimensions.sort((a, b) -> collator.compare(getDimensionDisplayName(a), getDimensionDisplayName(b)));
        englishDimensions.sort((a, b) -> getDimensionDisplayName(a).compareToIgnoreCase(getDimensionDisplayName(b)));
        
        options.addAll(overworldList);
        options.addAll(theEndList);
        options.addAll(theNetherList);
        options.addAll(chineseDimensions);
        options.addAll(englishDimensions);

        return options;
    }

    private String getDimensionDisplayName(String dimensionId) {
        if ("群系".equals(dimensionId)) {
            return Text.translatable("better-biome-display.option.biome").getString();
        }
        if ("总维度".equals(dimensionId)) {
            return Text.translatable("better-biome-display.option.overall_dimension").getString();
        }

        // 优先实时翻译，确保不受预设覆盖的 dimensionIdToName 缓存影响，跟随游戏语言显示
        try {
            net.minecraft.util.Identifier dimId = net.minecraft.util.Identifier.of(dimensionId);
            if (dimId != null) {
                return HudRenderer.getDimensionName(dimId).getString();
            }
        } catch (Exception e) {
            // 解析失败时退回缓存
        }

        return ModConfig.backgroundDisplayConfig.dimensionIdToName.getOrDefault(dimensionId, dimensionId);
    }

    private boolean containsChinese(String str) {
        for (char c : str.toCharArray()) {
            if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    private boolean hasCustomDimensionConfig(String dimensionId) {
        for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
            if (dimensionId.equals(custom.dimensionId)) {
                return true;
            }
        }
        return false;
    }

    private void addCustomDimension() {
        if (selectedDimensionId.isEmpty()) {
            return;
        }
        if (hasCustomDimensionConfig(selectedDimensionId)) {
            return;
        }

        ModConfig.DimensionSoundConfig newConfig = new ModConfig.DimensionSoundConfig();
        newConfig.selectedSound = config.dimensionSound.selectedSound;
        newConfig.volume = config.dimensionSound.volume;
        newConfig.cooldown = config.dimensionSound.cooldown;
        newConfig.cooldownEnabled = config.dimensionSound.cooldownEnabled;
        newConfig.delay = config.dimensionSound.delay;

        config.customDimensionSounds.add(new ModConfig.CustomDimensionSound(selectedDimensionId, newConfig));
        HudRenderer.markConfigDirty();
        ModConfig.syncToGlobal();
    }

    private void deleteCustomDimension() {
        if (selectedDimensionId.isEmpty()) {
            return;
        }

        config.customDimensionSounds.removeIf(custom -> selectedDimensionId.equals(custom.dimensionId));
        HudRenderer.markConfigDirty();
        ModConfig.syncToGlobal();
    }

    private void addSoundSettings(int startX, int y) {
        int currentY = y;

        volumeSlider = new PreciseSliderWidget(startX, currentY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.volume", getCurrentVolume()), getCurrentVolume() / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                int volume = MathHelper.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Text.translatable("better-biome-display.volume", volume));
            }

            @Override
            protected void applyValue() {
                int volume = MathHelper.clamp((int) (this.value * 100), 0, 100);
                setCurrentVolume(volume);
            }
        };
        volumeSlider.setMessage(Text.translatable("better-biome-display.volume", getCurrentVolume()));
        addDrawableChild(volumeSlider);
        allWidgets.add(volumeSlider);
        currentY += WIDGET_HEIGHT + SPACING;

        delayInput = new PreciseSliderWidget(startX, currentY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.sound_delay", getCurrentDelay() / 10.0),
                getCurrentDelay() / 50.0, 0, 50) {
            @Override
            protected void updateMessage() {
                int delay = MathHelper.clamp((int) (this.value * 50), 0, 50);
                this.setMessage(Text.translatable("better-biome-display.sound_delay", delay / 10.0));
            }

            @Override
            protected void applyValue() {
                int delay = MathHelper.clamp((int) (this.value * 50), 0, 50);
                setCurrentDelay(delay);
            }
        };
        addDrawableChild(delayInput);
        allWidgets.add(delayInput);
        currentY += WIDGET_HEIGHT + SPACING;

        // 播放冷却文本框（范围0-18000，0.1秒单位，即0-30分钟）
        TextWidget cooldownLabel = new TextWidget(Text.translatable("better-biome-display.sound_cooldown"), textRenderer);
        cooldownLabel.setPosition(startX, currentY);
        addDrawableChild(cooldownLabel);
        allWidgets.add(cooldownLabel);

        cooldownInput = new TextFieldWidget(textRenderer, startX + 60, currentY, TEXT_FIELD_WIDTH, WIDGET_HEIGHT, Text.literal("")) {
            @Override
            public boolean keyPressed(KeyInput keyInput) {
                if (InputUtil.isKeyPressed(client.getWindow(), InputUtil.GLFW_KEY_ENTER)) {
                    validateCooldown();
                    isPreviewHudVisible = true;
                    setFocused(true);
                    return true;
                }
                return super.keyPressed(keyInput);
            }

            @Override
            public void setFocused(boolean focused) {
                super.setFocused(focused);
                if (!focused) {
                    validateCooldown();
                    isPreviewHudVisible = true;
                }
            }
        };
        cooldownInput.setText(String.valueOf(getCurrentCooldown()));
        cooldownInput.setMaxLength(6);
        cooldownInput.setChangedListener(text -> {
            String filtered = text.replaceAll("[^0-9]", "");
            if (!filtered.equals(text)) cooldownInput.setText(filtered);
        });
        addDrawableChild(cooldownInput);
        allWidgets.add(cooldownInput);
        currentY += WIDGET_HEIGHT + SPACING;

        // "预览当前音效"按钮：**仅全局设置界面**保留（原有机制，不动）。
        // 领域设置界面的音效模块**不显示**这个按钮（按用户要求：领域那边只删这一个按钮）。
        if (!domainMode) {
            previewSoundBtn = ButtonWidget.builder(Text.translatable("better-biome-display.preview_sound"), b -> {
                ModConfig.syncToGlobal();
                isInterfaceHidden = true;
                isPreviewHudVisible = false;
                setAllWidgetsEnabled(false);
                // 播放当前界面选择的音效（绕过冷却检查）
                HudRenderer.playPreviewSound(isBiomeModule, selectedDimensionId);
                HudRenderer.startPreviewAnimation(() -> {
                    isInterfaceHidden = false;
                    isPreviewHudVisible = true;
                    setAllWidgetsEnabled(true);
                    hideBtn.setMessage(Text.translatable("better-biome-display.hide_hud"));
                }, false, null);
                hideBtn.setMessage(Text.translatable("better-biome-display.show_hud"));
            }).dimensions(startX, currentY, WIDGET_WIDTH, WIDGET_HEIGHT).build();
            addDrawableChild(previewSoundBtn);
            allWidgets.add(previewSoundBtn);
        }
    }

    // ========== 领域模式：领域切换下拉框 + 删除按钮 ==========
    private void addDomainSelector(int startX, int y) {
        // 显示领域列表（单机含全部领域：自己创建 → 有权限 → 无权限；多人只显示可管理）
        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
        java.util.UUID playerId = mc.player != null ? mc.player.getUuid() : null;
        List<com.example.darksoulsstylepatch.domain.Domain> all =
                com.example.darksoulsstylepatch.domain.client.DomainManager.getDisplayList(playerId);
        List<String> names = new ArrayList<>();
        for (com.example.darksoulsstylepatch.domain.Domain d : all) {
            names.add(com.example.darksoulsstylepatch.domain.client.DomainManager.optionLabel(d, all));
        }
        String current = com.example.darksoulsstylepatch.domain.client.DomainManager.optionLabel(domain, all);

        domainDropdown = new ScrollableDropdownWidget(startX, y, DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Text.literal(current), names, selected -> {
            for (com.example.darksoulsstylepatch.domain.Domain d : all) {
                String dn = com.example.darksoulsstylepatch.domain.client.DomainManager.optionLabel(d, all);
                if (dn.equals(selected)) {
                    domain = d;
                    // 切换目标领域 = 开启该领域的新编辑会话（丢弃上一个领域的未保存改动）
                    SettingsEditSession.startDomain(d);
                    refreshAllWidgets();
                    isPreviewHudVisible = true;
                    break;
                }
            }
        });
        // 标志：自己创建无标志，别人创建有权限 ★，无权限 ☆
        domainDropdown.setMarkerProvider(selected -> {
            for (com.example.darksoulsstylepatch.domain.Domain d : all) {
                String dn = com.example.darksoulsstylepatch.domain.client.DomainManager.optionLabel(d, all);
                if (dn.equals(selected)) {
                    return com.example.darksoulsstylepatch.domain.client.DomainManager.domainMarker(d, playerId);
                }
            }
            return "";
        });
        addDrawableChild(domainDropdown);
        allWidgets.add(domainDropdown);

        // 切换表右侧一列（从上到下）：重命名 / 删除 / 修改当前领域
        int btnX = startX + DROPDOWN_WIDTH + SPACING;
        ButtonWidget renameDomainBtn = ButtonWidget.builder(
                Text.translatable("domain.button.rename"),
                b -> {
                    com.example.darksoulsstylepatch.domain.client.DomainCreationContext renameCtx =
                            new com.example.darksoulsstylepatch.domain.client.DomainCreationContext(null,
                                    com.example.darksoulsstylepatch.domain.client.DomainSelection.Mode.NEW);
                    renameCtx.editingDomain = domain;
                    renameCtx.pendingName = domain != null && domain.name != null ? domain.name : "";
                    MinecraftClient.getInstance().setScreen(new com.example.darksoulsstylepatch.domain.client.DomainNamingScreen(renameCtx));
                })
                .dimensions(btnX, y, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(renameDomainBtn);
        allWidgets.add(renameDomainBtn);

        ButtonWidget deleteDomainBtn = ButtonWidget.builder(
                Text.translatable("domain.button.delete"),
                b -> {
                    // 仅创建者可删除：非创建者（自然领域/他人领域）无权限，直接提示
                    // 单机（含局域网房主）：放行，可删除所有领域
                    net.minecraft.client.MinecraftClient delMc = net.minecraft.client.MinecraftClient.getInstance();
                    java.util.UUID delPlayerId = delMc.player != null ? delMc.player.getUuid() : null;
                    boolean isLocalSingle = com.example.darksoulsstylepatch.domain.client.DomainManager.isSingleplayerLocal();
                    if (!isLocalSingle && (domain == null || domain.owner == null || delPlayerId == null || !domain.owner.equals(delPlayerId))) {
                        if (delMc.player != null) {
                            delMc.player.sendMessage(Text.translatable("domain.error.delete_owner"), true);
                        }
                        return;
                    }
                    delMc.setScreen(
                            new com.example.darksoulsstylepatch.domain.client.DomainDeleteConfirmScreen(domain, () -> {
                                com.example.darksoulsstylepatch.domain.client.DomainManager.remove(domain);
                                close();
                            }));
                })
                .dimensions(btnX, y + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(deleteDomainBtn);
        allWidgets.add(deleteDomainBtn);

        ButtonWidget modifyDomainBtn = ButtonWidget.builder(
                Text.translatable("domain.button.modify_current"),
                b -> {
                    // 进入领域可编辑状态：先申请服务端编辑锁（防并发修改），成功才进入编辑
                    com.example.darksoulsstylepatch.domain.client.DomainInputHandler.beginShapeEdit(domain,
                            this::close,
                            lockerName -> {
                                if (net.minecraft.client.MinecraftClient.getInstance().player != null) {
                                    net.minecraft.client.MinecraftClient.getInstance().player
                                            .sendMessage(Text.translatable("domain.edit.locked",
                                                    lockerName == null || lockerName.isEmpty() ? "?" : lockerName), true);
                                }
                            });
                })
                .dimensions(btnX, y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(modifyDomainBtn);
        allWidgets.add(modifyDomainBtn);

        // 修改当前所在领域：找到玩家当前所在位置的领域并进入其修改状态
        ButtonWidget modifyHereDomainBtn = ButtonWidget.builder(
                Text.translatable("domain.button.modify_here"),
                b -> {
                    com.example.darksoulsstylepatch.domain.Domain here = findDomainAtPlayer();
                    if (here != null) {
                        com.example.darksoulsstylepatch.domain.client.DomainInputHandler.beginShapeEdit(here,
                                this::close,
                                lockerName -> {
                                    if (net.minecraft.client.MinecraftClient.getInstance().player != null) {
                                        net.minecraft.client.MinecraftClient.getInstance().player
                                                .sendMessage(Text.translatable("domain.edit.locked",
                                                        lockerName == null || lockerName.isEmpty() ? "?" : lockerName), true);
                                    }
                                });
                    } else {
                        net.minecraft.client.toast.SystemToast.add(
                                MinecraftClient.getInstance().getToastManager(),
                                net.minecraft.client.toast.SystemToast.Type.WORLD_BACKUP,
                                Text.translatable("domain.button.modify_here"),
                                Text.translatable("domain.not_in_domain"));
                    }
                })
                .dimensions(btnX, y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(modifyHereDomainBtn);
        allWidgets.add(modifyHereDomainBtn);
    }

    /** 查找玩家当前所在位置的可管理领域（自己创建或有权限）。 */
    private static com.example.darksoulsstylepatch.domain.Domain findDomainAtPlayer() {
        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc.player == null) return null;
        net.minecraft.util.math.BlockPos pos = mc.player.getBlockPos();
        java.util.UUID me = mc.player.getUuid();
        // 单机/房主：可检测任意领域；多人：只检测自己有权限的领域
        for (com.example.darksoulsstylepatch.domain.Domain d : com.example.darksoulsstylepatch.domain.client.DomainManager.getEditable(me)) {
            if (d.shape != null && !d.shape.isEmpty() && d.shape.contains(pos.getX(), pos.getY(), pos.getZ())) {
                return d;
            }
        }
        return null;
    }

    // ========== 领域模式：自定义音效选择（无预设系统，但位置与全局模式的自定义音效一致） ==========
    /**
     * 构建音效下拉选项：**资源库音效（★，在上）** + 本地音效（"空" + 本地音效，在下）。
     * 返回资源库项数量，供 setStarByIndex 只给上组标★。
     */
    private int rebuildSoundDropdownOptions(List<String> out) {
        out.clear();
        // 资源库分组**只在"限制模式 + 领域模式"下列出**：自由模式只列玩家自己的音效；
        // **全局设置界面（非领域）绝不列资源库**（领域不掺全局）。
        List<String> lib = (domainMode
                && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isServerRestrictMode())
                ? com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getLibraryNames(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND.name())
                : java.util.Collections.emptyList();
        out.addAll(lib);
        out.add("空");
        for (String s : ModConfig.availableSounds) {
            if (!"无".equals(s)) out.add(s);
        }
        return lib.size();
    }

    private void addSoundDropdown(int startX, int y) {
        // 与 addPresetControls 中自定义音效部分保持一致的纵向位置
        int soundY = y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + 10;

        ModConfig.scanSoundFolder();

        TextWidget soundLabel = new TextWidget(Text.translatable("better-biome-display.sound"), textRenderer);
        soundLabel.setPosition(startX, soundY);
        addDrawableChild(soundLabel);
        allWidgets.add(soundLabel);

        List<String> soundOptions = new ArrayList<>();
        librarySoundCount = rebuildSoundDropdownOptions(soundOptions);

        String currentSound = getCurrentSound();
        // 引用值不在当前列表里（例如限制模式下别人领域引用的非库音效、或本地没有该文件）→ **照样显示它**，
        // 不能退回"空"（那会让人误以为这个领域没设置音效）
        if (currentSound == null || currentSound.isEmpty()) currentSound = "空";

        soundDropdown = new ScrollableDropdownWidget(
                startX, soundY + textRenderer.fontHeight + SPACING,
                DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Text.literal(currentSound),
                soundOptions,
                selectedSound -> {
                    setCurrentSound(selectedSound);
                    soundDropdown.setMessage(Text.literal(selectedSound));
                    isPreviewHudVisible = true;
                }
        );
        // 记录"用户点的是资源库分组还是本地分组"（仅记录来源，不改动下拉显示/列表/去重）
        soundDropdown.setIndexedSelectCallback((idx, name) -> {
            // 双重判定：既看分组下标，也核对"名字确实在资源库清单里"（避免计数与列表不同步时把库文件误记成本地来源）
            boolean fromLibrary = idx < librarySoundCount
                    && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isLibraryName(
                            com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND.name(), name);
            setCurrentSoundFromLibrary(fromLibrary);
            if ("空".equals(name)) {
                return;
            }
            if (!domainMode) LocalLimitNotice.warnSound(name);
            if (fromLibrary) {
                com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureLibraryResource(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND, name);
            }
            // 已按用户要求去掉"限制模式下选了非库文件"的提示词
        });
        soundDropdown.setStarByIndex(idx -> idx < librarySoundCount);
        // 选择框标志以"实际记录的来源"为准：同名本地音效不能被误标成★
        soundDropdown.setClosedMarkerSupplier(() -> domainMode
                ? (domain != null && domain.soundConfig != null
                        && Boolean.TRUE.equals(domain.soundConfig.selectedSoundFromLibrary) ? "★" : "")
                : null);
        soundDropdown.setRefreshOptionsCallback(() -> {
            ModConfig.scanSoundFolder();
            List<String> options = new ArrayList<>();
            librarySoundCount = rebuildSoundDropdownOptions(options);
            return options;
        });
        com.example.darksoulsstylepatch.domain.client.DomainResourceManager.refreshLibraryList(
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND.name());
        addDrawableChild(soundDropdown);
        allWidgets.add(soundDropdown);

        ButtonWidget openFolderBtn = ButtonWidget.builder(Text.translatable("better-biome-display.open_folder"), b -> {
            try {
                File soundDir = new File(MinecraftClient.getInstance().runDirectory, "config/better-biome-display/sounds/");
                FolderOpener.openFolder(soundDir);
            } catch (Exception e) {
                System.err.println("[BBD] 打开音效文件夹失败: " + e.getMessage());
            }
        }).dimensions(startX + DROPDOWN_WIDTH + SPACING, soundY + textRenderer.fontHeight + SPACING,
                SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(openFolderBtn);
        allWidgets.add(openFolderBtn);
    }

    private void addPresetControls(int startX, int y) {
            TextWidget presetLabel = new TextWidget(Text.translatable("better-biome-display.preset"), textRenderer);
            presetLabel.setPosition(startX, y);
            addDrawableChild(presetLabel);
            allWidgets.add(presetLabel);

            ButtonWidget presetOpenFolderBtn = ButtonWidget.builder(Text.translatable("better-biome-display.open_folder"), b -> {
                try {
                    // 打开"当前生效的预设目录"（限制模式下为 presets_restrict），避免看到对方预设
                    FolderOpener.openFolder(ModConfig.getPresetsDir());
                } catch (Exception e) {
                    System.err.println("[BBD] 打开预设文件夹失败：" + e.getMessage());
                }
            }).dimensions(startX + DROPDOWN_WIDTH + SPACING, y, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
            addDrawableChild(presetOpenFolderBtn);
            allWidgets.add(presetOpenFolderBtn);

            // 重命名按钮（在"打开文件夹"按钮左侧）：进入重命名界面，同步修改预设名与文件名
            ButtonWidget renamePresetBtn = ButtonWidget.builder(Text.translatable("better-biome-display.rename_preset"), b -> {
                String cur = ModConfig.currentPresetName;
                if (cur.isEmpty() || !ModConfig.presets.containsKey(cur)) {
                    if (client.player != null) {
                        client.player.sendMessage(Text.translatable("better-biome-display.preset.need_select"), false);
                    }
                    return;
                }
                String currentName = cur;
                client.setScreen(new PresetNamingScreen(
                        Text.translatable("better-biome-display.rename_preset"), currentName,
                        newName -> {
                            if (ModConfig.renamePreset(currentName, newName) != null) {
                                client.setScreen(this);
                                isPreviewHudVisible = true;
                            } else {
                                client.setScreen(this);
                            }
                        }, this));
            }).dimensions(startX + DROPDOWN_WIDTH - SMALL_BTN_WIDTH, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
            addDrawableChild(renamePresetBtn);
            allWidgets.add(renamePresetBtn);

            ModConfig.loadPresets();
            List<String> presetNames = new ArrayList<>(ModConfig.presets.keySet());
            java.text.Collator collator = java.text.Collator.getInstance(java.util.Locale.CHINA);
            presetNames.sort(collator);

            String dropdownMessage = ModConfig.currentPresetName.isEmpty() ? Text.translatable("better-biome-display.select_preset").getString() : ModConfig.currentPresetName;

            presetDropdown = new ScrollableDropdownWidget(
                    startX, y + WIDGET_HEIGHT + SPACING,
                    DROPDOWN_WIDTH, WIDGET_HEIGHT,
                    Text.literal(dropdownMessage),
                    presetNames,
                    selectedPreset -> {
                        if (ModConfig.presets.containsKey(selectedPreset)) {
                            if (domainMode) {
                                // 领域模式：只应用群系三模块（领域预设/全局预设双向通用）
                                if (ModConfig.loadDomainPreset(selectedPreset, domain)) {
                                    client.setScreen(this);
                                    isPreviewHudVisible = true;
                                }
                            } else {
                                ModConfig.loadPreset(selectedPreset);
                                client.setScreen(this);
                                isPreviewHudVisible = true;
                            }
                        }
                    }
            );
            presetDropdown.setRefreshOptionsCallback(() -> {
                ModConfig.loadPresets();
                List<String> refreshedNames = new ArrayList<>(ModConfig.presets.keySet());
                java.text.Collator refreshCollator = java.text.Collator.getInstance(java.util.Locale.CHINA);
                refreshedNames.sort(refreshCollator);
                return refreshedNames;
            });
            addDrawableChild(presetDropdown);
            allWidgets.add(presetDropdown);

            ButtonWidget savePresetBtn = ButtonWidget.builder(Text.translatable("better-biome-display.save_preset"), b -> {
                // 保存预设 = 进入命名界面输入名称（文件名即显示名），领域模式存当前领域整套三模块、全局模式存全局配置
                client.setScreen(new PresetNamingScreen(
                        Text.translatable("better-biome-display.save_preset"),
                        domainMode ? ModConfig.getNextDomainPresetName() : ModConfig.getNextPresetName(),
                        newName -> {
                            if (domainMode) {
                                ModConfig.saveDomainPreset(newName, domain);
                            } else {
                                ModConfig.saveNewPreset(newName);
                            }
                            client.setScreen(this);
                            isPreviewHudVisible = true;
                        }, this));
            }).dimensions(startX + DROPDOWN_WIDTH + SPACING, y + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
            addDrawableChild(savePresetBtn);
            allWidgets.add(savePresetBtn);

            int btnY = y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING;

            exportPresetBtn = ButtonWidget.builder(Text.translatable("better-biome-display.export_preset"), b -> {
                if (!ModConfig.currentPresetName.isEmpty() && ModConfig.presets.containsKey(ModConfig.currentPresetName)) {
                    PresetManager.exportPreset(ModConfig.currentPresetName);
                    client.setScreen(this);
                }
            }).dimensions(startX, btnY, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
            addDrawableChild(exportPresetBtn);
            allWidgets.add(exportPresetBtn);

            importPresetBtn = ButtonWidget.builder(Text.translatable("better-biome-display.import_preset"), b -> {
                PresetManager.importPresets();
                client.setScreen(this);
            }).dimensions(startX + SMALL_BTN_WIDTH + 10 + SPACING, btnY, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
            addDrawableChild(importPresetBtn);
            allWidgets.add(importPresetBtn);
            // 限制模式：禁用导入/导出预设
            updateRestrictPresetButtons();

            ButtonWidget overwritePresetBtn = ButtonWidget.builder(Text.translatable("better-biome-display.overwrite_preset"), b -> {
                String cur = ModConfig.currentPresetName;
                if (cur.isEmpty() || !ModConfig.presets.containsKey(cur)) {
                    if (client.player != null) {
                        client.player.sendMessage(Text.translatable("better-biome-display.preset.need_select"), false);
                    }
                    return;
                }
                // 领域模式：选中全局预设（非领域预设）时提示无法覆盖，防误触
                if (domainMode && !ModConfig.isDomainPresetName(cur)) {
                    if (client.player != null) {
                        client.player.sendMessage(Text.translatable("better-biome-display.preset.cannot_overwrite_global"), false);
                    }
                    return;
                }
                String currentName = cur;
                // 覆盖需二次确认，防止误触清掉原预设
                client.setScreen(new PresetConfirmScreen(
                        Text.translatable("better-biome-display.overwrite_preset"),
                        Text.translatable("better-biome-display.preset.overwrite_message", currentName),
                        () -> {
                            if (domainMode) {
                                ModConfig.overwriteDomainPreset(currentName, domain);
                            } else {
                                ModConfig.overwritePreset(currentName);
                            }
                            client.setScreen(this);
                            isPreviewHudVisible = true;
                        }, this));
            }).dimensions(startX + SMALL_BTN_WIDTH + 10 + SPACING + SMALL_BTN_WIDTH + 10 + SPACING, btnY, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
            addDrawableChild(overwritePresetBtn);
            allWidgets.add(overwritePresetBtn);

            // 音效按钮与背景界面的"自定义图片"按钮垂直对齐（最后的分隔从 SECTION_SPACING=15 改为 10，上移5px）
            int soundY = y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + 10;

            TextWidget soundLabel = new TextWidget(Text.translatable("better-biome-display.sound"), textRenderer);
            soundLabel.setPosition(startX, soundY);
            addDrawableChild(soundLabel);
            allWidgets.add(soundLabel);

            ModConfig.scanSoundFolder();

            List<String> soundOptions = new ArrayList<>();
            librarySoundCount = rebuildSoundDropdownOptions(soundOptions);

            String currentSound = getCurrentSound();
            if (!soundOptions.contains(currentSound)) {
                currentSound = "空";
            }

            soundDropdown = new ScrollableDropdownWidget(
                    startX, soundY + textRenderer.fontHeight + SPACING,
                    DROPDOWN_WIDTH, WIDGET_HEIGHT,
                    Text.literal(currentSound),
                    soundOptions,
                    selectedSound -> {
                        setCurrentSound(selectedSound);
                            soundDropdown.setMessage(Text.literal(selectedSound));
                            isPreviewHudVisible = true;
                        }
            );
            // 记录"用户点的是资源库分组还是本地分组"（仅记录来源，不改动下拉显示/列表/去重）
            soundDropdown.setIndexedSelectCallback((idx, name) -> {
                // 双重判定：既看分组下标，也核对"名字确实在资源库清单里"（避免计数与列表不同步时把库文件误记成本地来源）
                boolean fromLibrary = idx < librarySoundCount
                        && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isLibraryName(
                                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND.name(), name);
                setCurrentSoundFromLibrary(fromLibrary);
                if (!domainMode) LocalLimitNotice.warnSound(name);
                if ("空".equals(name)) {
                    return;
                }
                if (fromLibrary) {
                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureLibraryResource(
                            com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND, name);
                }
                // 已按用户要求去掉"限制模式下选了非库文件"的提示词
            });
            soundDropdown.setStarByIndex(idx -> idx < librarySoundCount);
            soundDropdown.setRefreshOptionsCallback(() -> {
                ModConfig.scanSoundFolder();
                List<String> options = new ArrayList<>();
                librarySoundCount = rebuildSoundDropdownOptions(options);
                return options;
            });
            com.example.darksoulsstylepatch.domain.client.DomainResourceManager.requestLibraryList(
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.SOUND.name());
            addDrawableChild(soundDropdown);
            allWidgets.add(soundDropdown);

            ButtonWidget openFolderBtn = ButtonWidget.builder(Text.translatable("better-biome-display.open_folder"), b -> {
                try {
                    File soundDir = new File(MinecraftClient.getInstance().runDirectory, "config/better-biome-display/sounds/");
                    FolderOpener.openFolder(soundDir);
                } catch (Exception e) {
                    System.err.println("[BBD] 打开音效文件夹失败: " + e.getMessage());
                }
            }).dimensions(startX + DROPDOWN_WIDTH + SPACING, soundY + textRenderer.fontHeight + SPACING,
                    SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
            addDrawableChild(openFolderBtn);
            allWidgets.add(openFolderBtn);
        }

    private void addBottomButtons(int startX, int y) {
        ButtonWidget cancelBtn = ButtonWidget.builder(Text.translatable("better-biome-display.button.cancel"), b -> {
            if (domainMode) {
                // 领域模式取消：还原领域三套参数（字体/背景/音效）到本次设置会话开始时的快照，不保存
                if (domain != null) {
                    SettingsEditSession.restoreDomain(domain);
                    HudRenderer.reloadCustomFont();
                    HudRenderer.markConfigDirty();
                }
                SettingsEditSession.end();
                if (cooldownInput != null) cooldownInput.setText(String.valueOf(getCurrentCooldown()));
                close();
                return;
            }
            // 全局模式取消：还原三模块全部全局配置到会话快照
            SettingsEditSession.restoreGlobal();
            HudRenderer.markConfigDirty();
            SettingsEditSession.end();
            if (cooldownInput != null) cooldownInput.setText(String.valueOf(getCurrentCooldown()));
            close();
        }).dimensions(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(cancelBtn);
        allWidgets.add(cancelBtn);

        ButtonWidget confirmBtn = ButtonWidget.builder(Text.translatable("better-biome-display.button.confirm"), b -> {
            confirmAndClose();
        }).dimensions(startX + WIDGET_WIDTH + SPACING, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(confirmBtn);
        allWidgets.add(confirmBtn);
    }

    // 确认并保存后退出（确认按钮与 ESC 键共用同一逻辑）
    private void confirmAndClose() {
        if (domainMode && domain != null) {
            // 参数还没下载完 → 不保存（否则会用默认值覆盖服务端真实参数）
            if (domain.soundConfig == null) {
                try {
                    net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
                    if (mc.player != null) {
                        mc.player.sendMessage(net.minecraft.text.Text.literal(
                                "领域参数还在加载，本次没有保存。请稍等一秒再打开设置界面。"), true);
                    }
                } catch (Exception ignored) {
                }
                SettingsEditSession.end();
                close();
                return;
            }
            // 点确认时文本框可能还在焦点中（未回车/未点空白）：先应用文本内容（夹范围/非法回原值）
            if (cooldownInput != null) validateCooldown();
            // **整次设置会话三个模块都没改动就不发保存**：避免"打开看一眼"就把别人领域参数覆盖
            if (!SettingsEditSession.domainEdited(domain)) {
                SettingsEditSession.end();
                close();
                return;
            }
            // 领域模式：三模块参数已直接修改 domain 对应快照，需写回领域管理器并持久化
            com.example.darksoulsstylepatch.domain.client.DomainManager.put(domain);
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendCreateUpdate(
                    domain, com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_PARAMS);
            // 保存后：若引用了"非资源库的本地文件"且服务器为限制模式，仅提示本玩家（消息栏）
            com.example.darksoulsstylepatch.domain.client.DomainResourceManager.warnLocalRefsOnDomainSaved(domain);
            SettingsEditSession.end();
            close();
            return;
        }
        if (cooldownInput != null) validateCooldown();
        ModConfig.syncToGlobal();
        SettingsEditSession.end();
        close();
    }

    // ESC 键：与确认按钮一致，保存后退出（触发重置逻辑）
    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyInput keyInput) {
        if (keyInput.key() == net.minecraft.client.util.InputUtil.GLFW_KEY_ESCAPE) {
            confirmAndClose();
            return true;
        }
        return super.keyPressed(keyInput);
    }

    private void addHelpButton(int x, int y) {
        this.helpBtn = ButtonWidget.builder(Text.literal("?"), b -> {}).dimensions(x, y, 16, WIDGET_HEIGHT).build();
        addDrawableChild(this.helpBtn);
        allWidgets.add(this.helpBtn);
    }

    private String getCurrentSound() {
        if (isBiomeModule) {
            return getSnd().selectedSound;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config.selectedSound;
                }
            }
        }
        return config.dimensionSound.selectedSound;
    }

    private void setCurrentSound(String sound) {
        if (isBiomeModule) {
            getSnd().selectedSound = sound;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.selectedSound = sound;
                    break;
                }
            }
        } else {
            config.dimensionSound.selectedSound = sound;
        }
    }

    // 记录当前音效是否来自资源库（同名时用于区分来源；不影响下拉显示）
    private void setCurrentSoundFromLibrary(boolean value) {
        if (isBiomeModule) {
            getSnd().selectedSoundFromLibrary = value;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.selectedSoundFromLibrary = value;
                    break;
                }
            }
        } else {
            config.dimensionSound.selectedSoundFromLibrary = value;
        }
    }

    private int getCurrentVolume() {
        if (isBiomeModule) {
            return getSnd().volume;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config.volume;
                }
            }
        }
        return config.dimensionSound.volume;
    }

    private void setCurrentVolume(int volume) {
        if (isBiomeModule) {
            getSnd().volume = volume;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.volume = volume;
                    break;
                }
            }
        } else {
            config.dimensionSound.volume = volume;
        }
    }

    

    private int getCurrentCooldown() {
        if (isBiomeModule) {
            return getSnd().cooldown;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config.cooldown;
                }
            }
        }
        return config.dimensionSound.cooldown;
    }

    private void setCurrentCooldown(int cooldown) {
        if (isBiomeModule) {
            getSnd().cooldown = cooldown;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.cooldown = cooldown;
                    break;
                }
            }
        } else {
            config.dimensionSound.cooldown = cooldown;
        }
    }

    private boolean getCurrentCooldownEnabled() {
        if (isBiomeModule) {
            return getSnd().cooldownEnabled;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config.cooldownEnabled;
                }
            }
        }
        return config.dimensionSound.cooldownEnabled;
    }

    private void setCurrentCooldownEnabled(boolean enabled) {
        if (isBiomeModule) {
            getSnd().cooldownEnabled = enabled;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.cooldownEnabled = enabled;
                    break;
                }
            }
        } else {
            config.dimensionSound.cooldownEnabled = enabled;
        }
    }

    private int getCurrentDelay() {
        if (isBiomeModule) {
            return getSnd().delay;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config.delay;
                }
            }
        }
        return config.dimensionSound.delay;
    }

    private void setCurrentDelay(int delay) {
        if (isBiomeModule) {
            getSnd().delay = delay;
        } else if (!selectedDimensionId.isEmpty() && hasCustomDimensionConfig(selectedDimensionId)) {
            for (ModConfig.CustomDimensionSound custom : config.customDimensionSounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.delay = delay;
                    break;
                }
            }
        } else {
            config.dimensionSound.delay = delay;
        }
    }

    private void refreshAllWidgets() {
        List<Element> childrenCopy = new ArrayList<>(children());
        for (Element child : childrenCopy) {
            remove(child);
        }
        allWidgets.clear();
        init();
    }

    private void savePreset(String presetName) {
        ModConfig.PresetData preset = ModConfig.presets.get(presetName);
        if (preset != null) {
            preset.soundConfig = ModConfig.copySoundConfig(config);
            ModConfig.saveConfig();
        }
    }

    private void loadPreset(String presetName) {
        ModConfig.PresetData preset = ModConfig.presets.get(presetName);
        if (preset != null) {
            config.biomeSound = preset.soundConfig.biomeSound;
            config.dimensionSound = preset.soundConfig.dimensionSound;
            config.customDimensionSounds = preset.soundConfig.customDimensionSounds;
            HudRenderer.markConfigDirty();
        }
    }

    private void deletePreset(String presetName) {
        ModConfig.presets.remove(presetName);
        ModConfig.saveConfig();
    }

    private void switchGlobalModule(ModConfig.ModuleEditor newModule) {
        ModConfig.currentGlobalModule = newModule;
        // 切模块 = 新界面，但复用同一个设置会话快照（保留未保存改动 / 保证取消能全量回退）
        SettingsEditSession.markModuleSwitch();
        if (domainMode) {
            // 领域模式：三大模块共享同一领域，跳转时传入领域参数
            switch (newModule) {
                // 切模块保留当前领域（keepSelectedDomain=true），不再跳回"参数切换表"第一个
                case BACKGROUND -> MinecraftClient.getInstance().setScreen(new BackgroundSettingsScreen(domain, true));
                case SOUND -> MinecraftClient.getInstance().setScreen(new SoundSettingsScreen(domain, true));
                case BIOME -> MinecraftClient.getInstance().setScreen(new BiomeSettingsScreen(domain, true));
            }
            return;
        }
        switch (newModule) {
            case BACKGROUND:
                MinecraftClient.getInstance().setScreen(new BackgroundSettingsScreen());
                break;
            case SOUND:
                MinecraftClient.getInstance().setScreen(new SoundSettingsScreen());
                break;
            case BIOME:
                MinecraftClient.getInstance().setScreen(new BiomeSettingsScreen());
                break;
        }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        if (isPreviewHudVisible && !HudRenderer.isPreviewingAnimation) {
            renderAllModulePreviews(context);
        }

        if (HudRenderer.isPreviewingAnimation) {
            HudRenderer.renderPreviewAnimationOnly(context);
        }

        if (!isInterfaceHidden) {
            super.render(context, mouseX, mouseY, delta);
            updateRestrictPresetButtons();

            if (moduleDropdown != null) {
                moduleDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
            if (soundDropdown != null) {
                soundDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
            if (presetDropdown != null) {
                presetDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
            if (domainDropdown != null) {
                domainDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
        } else {
            hideBtn.render(context, mouseX, mouseY, delta);
            previewBtn.render(context, mouseX, mouseY, delta);
        }

        checkHelpTooltip(mouseX, mouseY);
        if (showTooltip && !tooltipText.isEmpty()) {
            renderTooltip(context, tooltipText, tooltipX, tooltipY);
        }
    }

    private void checkHelpTooltip(int mouseX, int mouseY) {
        for (Element e : children()) {
            if (e instanceof ButtonWidget btn) {
                String text = btn.getMessage().getString();
                if ("?".equals(text) && btn.isMouseOver(mouseX, mouseY)) {
                    if (btn == this.moduleHelpBtn) {
                        tooltipText = getModuleHelpText();
                        isTopHelpBtn = true;
                    } else if (btn == this.presetHelpBtn) {
                        tooltipText = getPresetHelpText();
                        isTopHelpBtn = true;
                    } else if (btn == this.helpBtn) {
                        tooltipText = getSoundHelpText();
                        isTopHelpBtn = false;
                    }
                    tooltipX = mouseX;
                    tooltipY = mouseY;
                    showTooltip = true;
                    return;
                }
            }
        }
        showTooltip = false;
    }

    private String getSoundHelpText() {
        return Text.translatable(domainMode ? "better-biome-display.help.domain.sound" : "better-biome-display.help.sound").getString();
    }

    private String getModuleHelpText() {
        return Text.translatable(domainMode ? "better-biome-display.help.domain.module" : "better-biome-display.help.module").getString();
    }

    private String getPresetHelpText() {
        return Text.translatable(domainMode ? "better-biome-display.help.domain.preset" : "better-biome-display.help.preset").getString();
    }

    private void renderTooltip(DrawContext context, String text, int mouseX, int mouseY) {
        MinecraftClient mc = MinecraftClient.getInstance();
        String[] originalLines = text.split("\n");
        
        int screenWidth = mc.getWindow().getScaledWidth();
        int screenHeight = mc.getWindow().getScaledHeight();
        int fontHeight = mc.textRenderer.fontHeight;

        int maxLineWidth = 0;
        for (String line : originalLines) {
            int width = mc.textRenderer.getWidth(line);
            if (width > maxLineWidth) {
                maxLineWidth = width;
            }
        }

        boolean useTwoColumns = false;
        int totalWidth;
        int columnWidth;

        int singleColumnWidth = maxLineWidth + 8;
        int singleColumnHeight = originalLines.length * fontHeight + 8;

        if (singleColumnHeight > screenHeight - 40) {
            useTwoColumns = true;
            columnWidth = maxLineWidth;
            totalWidth = columnWidth * 2 + 8;
            if (totalWidth > screenWidth - 16) {
                totalWidth = screenWidth - 16;
                columnWidth = (totalWidth - 8) / 2;
            }
        } else {
            useTwoColumns = false;
            totalWidth = singleColumnWidth;
            columnWidth = totalWidth - 8;
        }

        java.util.List<String> wrappedLines = new java.util.ArrayList<>();
        for (String line : originalLines) {
            if (line.isEmpty()) {
                wrappedLines.add("");
                continue;
            }
            int lineWidth = mc.textRenderer.getWidth(line);
            if (lineWidth <= columnWidth) {
                wrappedLines.add(line);
            } else {
                StringBuilder currentLine = new StringBuilder();
                for (int i = 0; i < line.length(); i++) {
                    char c = line.charAt(i);
                    String testLine = currentLine.toString() + c;
                    if (mc.textRenderer.getWidth(testLine) > columnWidth && currentLine.length() > 0) {
                        wrappedLines.add(currentLine.toString());
                        currentLine = new StringBuilder();
                        currentLine.append(c);
                    } else {
                        currentLine.append(c);
                    }
                }
                if (currentLine.length() > 0) {
                    wrappedLines.add(currentLine.toString());
                }
            }
        }

        int totalHeight;
        java.util.List<String> firstColumnLines = new java.util.ArrayList<>();
        java.util.List<String> secondColumnLines = new java.util.ArrayList<>();
        
        if (useTwoColumns) {
            int maxLinesPerColumn = (screenHeight - 40 - 8) / fontHeight;
            
            java.util.List<java.util.List<String>> sections = new java.util.ArrayList<>();
            java.util.List<String> currentSection = new java.util.ArrayList<>();
            
            for (int i = 0; i < wrappedLines.size(); i++) {
                String line = wrappedLines.get(i);
                if (line.isEmpty()) {
                    if (!currentSection.isEmpty()) {
                        sections.add(new java.util.ArrayList<>(currentSection));
                        currentSection.clear();
                    }
                    sections.add(new java.util.ArrayList<>(java.util.Collections.singletonList("")));
                } else {
                    currentSection.add(line);
                }
            }
            if (!currentSection.isEmpty()) {
                sections.add(currentSection);
            }
            
            boolean firstColumnFull = false;
            
            for (java.util.List<String> section : sections) {
                if (section.size() == 1 && section.get(0).isEmpty()) {
                    if (!firstColumnFull && firstColumnLines.size() + 1 <= maxLinesPerColumn) {
                        firstColumnLines.add("");
                    } else if (!secondColumnLines.isEmpty() && !secondColumnLines.get(secondColumnLines.size() - 1).isEmpty()) {
                        secondColumnLines.add("");
                    }
                } else if (firstColumnFull) {
                    secondColumnLines.addAll(section);
                } else if (firstColumnLines.size() + section.size() <= maxLinesPerColumn) {
                    firstColumnLines.addAll(section);
                } else {
                    firstColumnFull = true;
                    secondColumnLines.addAll(section);
                }
            }
            
            totalHeight = Math.max(firstColumnLines.size(), secondColumnLines.size()) * fontHeight + 8;
        } else {
            totalHeight = wrappedLines.size() * fontHeight + 8;
        }

        int tooltipX = isTopHelpBtn ? 8 : Math.min(mouseX + 8, screenWidth - totalWidth - 8);
        tooltipX = Math.max(tooltipX, 8);
        if (tooltipX + totalWidth > screenWidth - 8) {
            tooltipX = screenWidth - totalWidth - 8;
        }

        int tooltipY = mouseY + 16;
        if (tooltipY + totalHeight > screenHeight) {
            tooltipY = Math.max(mouseY - totalHeight - 4, 8);
        }

        context.fill(tooltipX, tooltipY, tooltipX + totalWidth, tooltipY + totalHeight, 0xFF000000);

        int borderColor = 0xFFFFFFFF;
        context.fill(tooltipX, tooltipY, tooltipX + totalWidth, tooltipY + 1, borderColor);
        context.fill(tooltipX, tooltipY + totalHeight - 1, tooltipX + totalWidth, tooltipY + totalHeight, borderColor);
        context.fill(tooltipX, tooltipY, tooltipX + 1, tooltipY + totalHeight, borderColor);
        context.fill(tooltipX + totalWidth - 1, tooltipY, tooltipX + totalWidth, tooltipY + totalHeight, borderColor);

        if (useTwoColumns) {
            int dividerX = tooltipX + columnWidth + 4;
            context.fill(dividerX, tooltipY + 4, dividerX + 1, tooltipY + totalHeight - 4, borderColor);
            
            for (int i = 0; i < firstColumnLines.size(); i++) {
                context.drawText(mc.textRenderer, firstColumnLines.get(i), tooltipX + 4, tooltipY + 4 + i * fontHeight, 0xFFFFFFFF, false);
            }
            
            int secondColumnX = tooltipX + columnWidth + 8;
            for (int i = 0; i < secondColumnLines.size(); i++) {
                context.drawText(mc.textRenderer, secondColumnLines.get(i), secondColumnX, tooltipY + 4 + i * fontHeight, 0xFFFFFFFF, false);
            }
        } else {
            for (int i = 0; i < wrappedLines.size(); i++) {
                context.drawText(mc.textRenderer, wrappedLines.get(i), tooltipX + 4, tooltipY + 4 + i * fontHeight, 0xFFFFFFFF, false);
            }
        }
    }

    private void renderAllModulePreviews(DrawContext context) {
        int screenCenterX = this.width / 2;
        int screenCenterY = this.height / 2;

        if (domainMode) {
            // 领域模式：只显示当前领域的背景 + 字体 HUD
            if (domain != null) {
                if (domain.backgroundConfig != null) {
                    renderBackgroundPreview(context, screenCenterX, screenCenterY,
                            domain.backgroundConfig, false);
                }
                if (domain.textConfig != null) {
                    String domainName = domain.name == null || domain.name.isEmpty() ? "(未命名)" : domain.name;
                    // 与字体页/游戏内 HUD 同一规则（贴图优先），否则"本页逐字、字体页贴图"两套对齐基准
                    // 会让字体 HUD 看起来"莫名往右偏"：
                    //   ① 字体贴图 ② 本地字体库 ③ 沿用上一次成功的贴图 ④ 逐字（默认字体）
                    String selectedFont = domain.textConfig.getSelectedFont();
                    boolean useCustomFont = selectedFont != null && !selectedFont.isEmpty()
                            && !"默认".equals(selectedFont);
                    ModConfig.Stage stage = getStageFromConfig(domain.textConfig);
                    boolean drew = false;
                    if (useCustomFont) {
                        drew = com.example.darksoulsstylepatch.domain.client.DomainHudManager
                                .renderDomainTexturePreviewIfAvailable(
                                        context, screenCenterX, screenCenterY, domain, domainName, stage);
                        if (!drew) {
                            com.example.darksoulsstylepatch.client.HudRenderer.ensureFontLoaded(
                                    selectedFont, domain.textConfig.getFontResolution());
                            if (!com.example.darksoulsstylepatch.client.HudRenderer.isCustomFontRendererAvailable()) {
                                drew = com.example.darksoulsstylepatch.domain.client.DomainHudManager
                                        .renderLastGoodDomainTexturePreview(
                                                context, screenCenterX, screenCenterY, domain, domainName, stage);
                            }
                        }
                    }
                    if (!drew) {
                        renderModulePreview(context, screenCenterX, screenCenterY,
                                domain.textConfig,
                                Text.literal(domainName));
                    }
                }
            }
            return;
        }

        renderBackgroundPreview(context, screenCenterX, screenCenterY,
                ModConfig.backgroundDisplayConfig.defaultDimensionBackground, true);
        renderModulePreview(context, screenCenterX, screenCenterY,
                ModConfig.dimensionDisplayConfig,
                fixedDimensionName);
        renderBackgroundPreview(context, screenCenterX, screenCenterY,
                ModConfig.backgroundDisplayConfig.biomeBackground, false);
        renderModulePreview(context, screenCenterX, screenCenterY,
                ModConfig.biomeDisplayConfig,
                fixedBiomeName);
    }

    private void renderBackgroundPreview(DrawContext context, int screenCenterX, int screenCenterY,
                                         Object backgroundConfig, boolean isDimension) {
        int baseX, baseY;
        String selectedImage;
        boolean fromLibrary;
        ModConfig.Stage stage;

        if (backgroundConfig instanceof ModConfig.BiomeBackgroundConfig) {
            ModConfig.BiomeBackgroundConfig config = (ModConfig.BiomeBackgroundConfig) backgroundConfig;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            fromLibrary = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                    config.selectedImageFromLibrary,
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND, config.selectedImage);
            stage = config.stayStage;
        } else {
            ModConfig.DimensionBackgroundConfig config = (ModConfig.DimensionBackgroundConfig) backgroundConfig;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            fromLibrary = config.selectedImageFromLibrary;
            stage = config.stayStage;
        }

        float alpha = stage.opacity / 100.0f;
        if (alpha <= 0 || "空".equals(selectedImage)) return;

        int renderX = screenCenterX + baseX + stage.x;
        int renderY = screenCenterY + baseY + stage.y;

        float scaleX = stage.scaleX / 100.0f;
        float scaleY = stage.scaleY / 100.0f;

        Identifier textureId = HudRenderer.getBackgroundTexture(selectedImage, fromLibrary);
        if (textureId == null) return;

        try {
            var textureManager = MinecraftClient.getInstance().getTextureManager();
            var texture = textureManager.getTexture(textureId);
            if (texture instanceof NativeImageBackedTexture) {
                NativeImage image = ((NativeImageBackedTexture) texture).getImage();
                if (image != null) {
                    int imageWidth = image.getWidth();
                    int imageHeight = image.getHeight();

                    float drawWidth = imageWidth;
                    float drawHeight = imageHeight;

                    float drawLeft = renderX - drawWidth / 2;
                    float drawTop = renderY - drawHeight / 2;

                    int alphaInt = Math.max(0, Math.min(255, (int)(alpha * 255)));
                    int color = (alphaInt << 24) | 0xFFFFFF;

                    Matrix3x2f tempMatrix = new Matrix3x2f();
                    tempMatrix.set(context.getMatrices());
                    context.getMatrices().translate(renderX, renderY);
                    context.getMatrices().scale(scaleX, scaleY);
                    context.getMatrices().translate(-renderX, -renderY);

                    context.drawTexture(
                            net.minecraft.client.gl.RenderPipelines.GUI_TEXTURED,
                            textureId,
                            (int) drawLeft, (int) drawTop,
                            0, 0,
                            (int) drawWidth, (int) drawHeight,
                            imageWidth, imageHeight,
                            color
                    );

                    context.getMatrices().set(tempMatrix);
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 渲染背景预览失败：" + e.getMessage());
        }
    }

    private void renderModulePreview(DrawContext context, int screenCenterX, int screenCenterY,
                                     Object configObj, Text displayText) {
        int baseX, baseY, fontSize;
        boolean shadowEnabled, softShadowEnabled;
        int shadowX, shadowY;
        ModConfig.Stage stage;
        ModConfig.TextAlign textAlign;
        int outlineWidth;
        ModConfig.Stage fadeInStage, stayStage, fadeOutStage;
        int fadeInMs, stayMs, fadeOutMs;
        String selectedFont;
        int fontResolution;

        if (configObj instanceof ModConfig.BiomeDisplayConfig) {
            ModConfig.BiomeDisplayConfig config = (ModConfig.BiomeDisplayConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            fontSize = config.fontSize;
            shadowEnabled = config.shadowEnabled;
            softShadowEnabled = config.softShadowEnabled;
            shadowX = config.shadowX;
            shadowY = config.shadowY;
            fadeInStage = config.fadeInStage;
            stayStage = config.stayStage;
            fadeOutStage = config.fadeOutStage;
            fadeInMs = config.fadeInStage.time * 100;
            stayMs = config.stayStage.time * 100;
            fadeOutMs = config.fadeOutStage.time * 100;
            textAlign = config.textAlign;
            outlineWidth = config.outlineWidth;
            selectedFont = config.selectedFont;
            fontResolution = config.fontResolution;
        } else {
            ModConfig.DimensionDisplayConfig config = (ModConfig.DimensionDisplayConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            fontSize = config.fontSize;
            shadowEnabled = config.shadowEnabled;
            softShadowEnabled = config.softShadowEnabled;
            shadowX = config.shadowX;
            shadowY = config.shadowY;
            fadeInStage = config.fadeInStage;
            stayStage = config.stayStage;
            fadeOutStage = config.fadeOutStage;
            fadeInMs = config.fadeInStage.time * 100;
            stayMs = config.stayStage.time * 100;
            fadeOutMs = config.fadeOutStage.time * 100;
            textAlign = config.textAlign;
            outlineWidth = config.outlineWidth;
            selectedFont = config.selectedFont;
            fontResolution = config.fontResolution;
        }

        if (!HudRenderer.isPreviewingAnimation) {
            stage = getStageFromConfig(configObj);
            renderPreviewStage(context, screenCenterX, screenCenterY, baseX, baseY, fontSize,
                    shadowEnabled, softShadowEnabled, shadowX, shadowY, stage, textAlign,
                    outlineWidth, displayText, selectedFont, fontResolution);
            return;
        }

        long totalMs = (long) fadeInMs + stayMs + fadeOutMs;
        totalMs = Math.max(1, totalMs);
        long elapsedMs = System.currentTimeMillis() - HudRenderer.previewStartTime;
        elapsedMs %= totalMs;

        float alpha;
        ModConfig.Stage fromStage;
        ModConfig.Stage toStage;
        float progress = 0.0f;

        if (elapsedMs <= fadeInMs) {
            progress = fadeInMs > 0 ? (float) elapsedMs / fadeInMs : 1.0f;
            fromStage = fadeInStage;
            toStage = stayStage;
            alpha = MathHelper.lerp(progress, fromStage.opacity / 100.0f, toStage.opacity / 100.0f);
        } else if (elapsedMs <= fadeInMs + stayMs) {
            fromStage = stayStage;
            toStage = stayStage;
            alpha = stayStage.opacity / 100.0f;
        } else if (elapsedMs <= totalMs) {
            progress = fadeOutMs > 0 ? (float) (elapsedMs - fadeInMs - stayMs) / fadeOutMs : 1.0f;
            fromStage = stayStage;
            toStage = fadeOutStage;
            alpha = MathHelper.lerp(progress, fromStage.opacity / 100.0f, toStage.opacity / 100.0f);
        } else {
            return;
        }

        ModConfig.Stage currentStage = interpolateStage(fromStage, toStage, progress);
        renderPreviewStage(context, screenCenterX, screenCenterY, baseX, baseY, fontSize,
                shadowEnabled, softShadowEnabled, shadowX, shadowY, currentStage, textAlign,
                outlineWidth, displayText, selectedFont, fontResolution);
    }

    private void renderPreviewStage(DrawContext context, int screenCenterX, int screenCenterY,
                                     int baseX, int baseY, int fontSize,
                                     boolean shadowEnabled, boolean softShadowEnabled,
                                     int shadowX, int shadowY, ModConfig.Stage stage,
                                     ModConfig.TextAlign textAlign, int outlineWidth,
                                     Text displayText, String selectedFont, int fontResolution) {
        float alpha = stage.opacity / 100.0f;
        if (alpha <= 0) return;

        int renderX = screenCenterX + baseX + stage.x;
        int renderY = screenCenterY + baseY + stage.y;

        int alphaInt = Math.max(0, Math.min(255, (int)(alpha * 255)));
        int colorR = Math.max(0, Math.min(255, stage.r));
        int colorG = Math.max(0, Math.min(255, stage.g));
        int colorB = Math.max(0, Math.min(255, stage.b));
        int textColor = (alphaInt << 24) | (colorR << 16) | (colorG << 8) | colorB;

        float fontSizeScale = Math.max(0.01f, fontSize / 100.0f);
        float stageScaleX = Math.max(0.01f, stage.scaleX / 100.0f);
        float stageScaleY = Math.max(0.01f, stage.scaleY / 100.0f);
        float totalScaleX = fontSizeScale * stageScaleX;
        float totalScaleY = fontSizeScale * stageScaleY;

        float textWidth;
        float fontHeight;
        float drawLeft;
        float drawTop = renderY;

        boolean useCustomFont = !"默认".equals(selectedFont);
        if (useCustomFont) {
            HudRenderer.ensureFontLoaded(selectedFont, fontResolution);
            textWidth = HudRenderer.getCustomFontStringWidth(displayText.getString(), 1.0f);
            fontHeight = HudRenderer.getCustomFontHeight();
        } else {
            textWidth = textRenderer.getWidth(displayText);
            fontHeight = textRenderer.fontHeight;
        }

        switch (textAlign) {
            case LEFT:
                drawLeft = renderX - textWidth;
                break;
            case RIGHT:
                drawLeft = renderX;
                break;
            case CENTER:
            default:
                drawLeft = renderX - textWidth / 2.0f;
                break;
        }

        float pivotX = drawLeft + textWidth / 2.0f;
        float pivotY = drawTop + fontHeight / 2.0f;

        tempMatrix.set(context.getMatrices());
        context.getMatrices().translate(pivotX, pivotY);
        context.getMatrices().scale(totalScaleX, totalScaleY);
        context.getMatrices().translate(-pivotX, -pivotY);

        if (shadowEnabled && alphaInt > 0) {
            if (softShadowEnabled) {
                int softShadowAlphaInt = Math.max(0, Math.min(255, (int)(alphaInt * 0.25f)));
                int softShadowColor = (softShadowAlphaInt << 24) | 0x000000;
                softShadowMatrix.set(context.getMatrices());
                float softShadowOffsetX = (float) (shadowX + 1) / fontSizeScale / 2.0f;
                float softShadowOffsetY = (float) (shadowY + 1) / fontSizeScale / 2.0f;
                context.getMatrices().translate(softShadowOffsetX, softShadowOffsetY);
                drawPreviewText(context, displayText, drawLeft, drawTop, softShadowColor, outlineWidth, fontSizeScale, selectedFont, fontResolution);
                context.getMatrices().set(softShadowMatrix);
            }

            int shadowAlphaInt = Math.max(0, Math.min(255, (int)(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            shadowMatrix.set(context.getMatrices());
            float shadowOffsetX = (float) shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float) shadowY / fontSizeScale / 2.0f;
            context.getMatrices().translate(shadowOffsetX, shadowOffsetY);
            drawPreviewText(context, displayText, drawLeft, drawTop, shadowColor, outlineWidth, fontSizeScale, selectedFont, fontResolution);
            context.getMatrices().set(shadowMatrix);
        }

        drawPreviewText(context, displayText, drawLeft, drawTop, textColor, outlineWidth, fontSizeScale, selectedFont, fontResolution);

        context.getMatrices().set(tempMatrix);
    }

    private ModConfig.Stage interpolateStage(ModConfig.Stage from, ModConfig.Stage to, float progress) {
        progress = Math.max(0.0f, Math.min(1.0f, progress));
        ModConfig.Stage result = new ModConfig.Stage();
        result.x = from.x + Math.round((to.x - from.x) * progress);
        result.y = from.y + Math.round((to.y - from.y) * progress);
        result.r = from.r + Math.round((to.r - from.r) * progress);
        result.g = from.g + Math.round((to.g - from.g) * progress);
        result.b = from.b + Math.round((to.b - from.b) * progress);
        result.opacity = Math.round(from.opacity + (to.opacity - from.opacity) * progress);
        result.scaleX = Math.round(from.scaleX + (to.scaleX - from.scaleX) * progress);
        result.scaleY = Math.round(from.scaleY + (to.scaleY - from.scaleY) * progress);
        return result;
    }

    private ModConfig.Stage getStageFromConfig(Object configObj) {
        if (configObj instanceof ModConfig.BiomeDisplayConfig) {
            ModConfig.BiomeDisplayConfig config = (ModConfig.BiomeDisplayConfig) configObj;
            switch (ModConfig.currentGlobalStage) {
                case FADEIN: return config.fadeInStage;
                case STAY: return config.stayStage;
                case FADEOUT: return config.fadeOutStage;
            }
            return config.stayStage;
        } else if (configObj instanceof ModConfig.DimensionDisplayConfig) {
            ModConfig.DimensionDisplayConfig config = (ModConfig.DimensionDisplayConfig) configObj;
            switch (ModConfig.currentGlobalStage) {
                case FADEIN: return config.fadeInStage;
                case STAY: return config.stayStage;
                case FADEOUT: return config.fadeOutStage;
            }
            return config.stayStage;
        }
        return new ModConfig.Stage();
    }

    private void drawPreviewText(DrawContext context, Text text, float x, float y, int color) {
        drawPreviewText(context, text, x, y, color, 0, 1.0f, "默认", 2);
    }

    private void drawPreviewText(DrawContext context, Text text, float x, float y, int color, int outlineWidth, float fontSizeScale) {
        drawPreviewText(context, text, x, y, color, outlineWidth, fontSizeScale, "默认", 2);
    }

    private void drawPreviewText(DrawContext context, Text text, float x, float y, int color, int outlineWidth, float fontSizeScale,
                                 String selectedFont, int fontResolution) {
        String textStr = text.getString();
        boolean useCustomFont = !"默认".equals(selectedFont);
        if (useCustomFont && HudRenderer.hasCustomFont()) {
            float extraScale = 1.0f;
            if (outlineWidth > 0) {
                int alpha = (color >> 24) & 0xFF;
                int outlineColor = (alpha << 24) | 0x000000;
                HudRenderer.drawCustomFontStringWithOutline(context, textStr, x, y, color, extraScale);
            } else {
                HudRenderer.drawCustomFontString(context, textStr, x, y, color, extraScale);
            }
        } else {
            context.drawText(textRenderer, text, (int) x, (int) y, color, false);
        }
    }

    private boolean isMouseOver(int mouseX, int mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }



    private Text getCurrentBiomeText() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            return Text.translatable("better-biome-display.unknown_biome");
        }
        net.minecraft.util.math.BlockPos pos = mc.player.getBlockPos();
        var biomeEntry = mc.world.getBiome(pos);
        var biomeKey = biomeEntry.getKey().orElse(null);
        if (biomeKey == null) {
            return Text.translatable("better-biome-display.unknown_biome");
        }
        net.minecraft.util.Identifier biomeId = biomeKey.getValue();
        return HudRenderer.getBiomeName(biomeId);
    }

    private Text getCurrentDimensionText() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            return Text.translatable("better-biome-display.unknown_dimension");
        }
        var dimensionKey = mc.world.getRegistryKey();
        net.minecraft.util.Identifier dimensionId = dimensionKey.getValue();
        return HudRenderer.getDimensionName(dimensionId);
    }

    private void validateCooldown() {
        // 总维度/单独维度下禁止播放冷却设置，不应用修改
        if (!isBiomeModule) {
            cooldownInput.setText(String.valueOf(getCurrentCooldown()));
            return;
        }
        try {
            int val = Integer.parseInt(cooldownInput.getText());
            val = Math.max(0, Math.min(18000, val));
            setCurrentCooldown(val);
            cooldownInput.setText(String.valueOf(val));
        } catch (NumberFormatException e) {
            cooldownInput.setText(String.valueOf(getCurrentCooldown()));
        }
    }

    @Override
    public void close() {
        // 记住"关闭时停在哪个领域"：本次世界会话内，下次打开管理之书直接回到这个领域
        if (domainMode && domain != null) {
            com.example.darksoulsstylepatch.domain.client.DomainManager.setLastOpenedDomain(domain.id);
        }
        super.close();
        HudRenderer.isInSettingsScreen = false;
    }

    private static class PreciseSliderWidget extends SliderWidget {
        private final double minValue;
        private final double maxValue;

        public PreciseSliderWidget(int x, int y, int width, int height, Text message, double value, double min, double max) {
            super(x, y, width, height, message, value);
            this.minValue = min;
            this.maxValue = max;
        }

        @Override
        protected void applyValue() {}

        @Override
        protected void updateMessage() {}

        public double getActualValue() {
            return minValue + (maxValue - minValue) * this.value;
        }

        @Override
        public boolean keyPressed(net.minecraft.client.input.KeyInput keyInput) {
            int keyCode = keyInput.key();
            if (keyCode == net.minecraft.client.util.InputUtil.GLFW_KEY_LEFT) {
                double currentVal = getActualValue();
                double newVal = Math.max(minValue, currentVal - 1);
                this.value = (newVal - minValue) / (maxValue - minValue);
                updateMessage();
                applyValue();
                return true;
            } else if (keyCode == net.minecraft.client.util.InputUtil.GLFW_KEY_RIGHT) {
                double currentVal = getActualValue();
                double newVal = Math.min(maxValue, currentVal + 1);
                this.value = (newVal - minValue) / (maxValue - minValue);
                updateMessage();
                applyValue();
                return true;
            }
            return super.keyPressed(keyInput);
        }
    }
}
