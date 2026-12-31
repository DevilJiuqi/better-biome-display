package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.config.ModConfig;
import com.example.darksoulsstylepatch.config.PresetManager;
import com.example.darksoulsstylepatch.util.FolderOpener;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import java.awt.Desktop;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SoundSettingsScreen extends Screen {
    private final List<GuiEventListener> allWidgets = new ArrayList<>();
    private boolean isInterfaceHidden = false;
    private boolean isPreviewHudVisible = true;

    private final Map<String, String> dimensionNameToId = new HashMap<>();

    private ModConfig.SoundDisplayConfig config = ModConfig.soundDisplayConfig;

    private static final int WIDGET_WIDTH = 68;
    private static final int WIDGET_HEIGHT = 14;
    private static final int SMALL_BTN_WIDTH = 40;
    private static final int SPACING = 2;
    private static final int TEXT_FIELD_WIDTH = 44;
    private static final int DROPDOWN_WIDTH = 74;
    private static final int SECTION_SPACING = 15;

    private int screenCenterX;
    private int screenCenterY;

    private Button hideBtn;
    private Button previewBtn;
    private Button addDimensionBtn;
    private Button deleteDimensionBtn;
    private Button previewSoundBtn;

    private Button moduleHelpBtn;
    private Button presetHelpBtn;
    private Button helpBtn;
    private Button openFolderBtn;

    private ScrollableDropdownWidget moduleDropdown;
    private ScrollableDropdownWidget soundDropdown;
    private ScrollableDropdownWidget presetDropdown;

    

    private EditBox cooldownInput;
    private PreciseSliderWidget delayInput;

    private PreciseSliderWidget volumeSlider;

    // 顶部模块按钮引用（用于状态判断，避免依赖按钮文字，国际化后文字比较会失效）
    private Button moduleFontBtn;
    private Button moduleBackgroundBtn;
    private Button moduleSoundBtn;

    private Component fixedBiomeName = Component.translatable("better-biome-display.unknown_biome");
    private Component fixedDimensionName = Component.translatable("better-biome-display.unknown_dimension");

    private boolean isBiomeModule = true;
    private String selectedDimensionId = "";

    private String tooltipText = "";
    private int tooltipX = 0;
    private int tooltipY = 0;
    private boolean showTooltip = false;
    private boolean isTopHelpBtn = false;

    public SoundSettingsScreen() {
        super(Component.translatable("better-biome-display.title.sound"));
        SettingsEditSession.ensureGlobalSession();
        ModConfig.currentGlobalStage = ModConfig.StageEditor.STAY;
        ModConfig.currentGlobalModule = ModConfig.ModuleEditor.SOUND;
        fixedBiomeName = getCurrentBiomeText();
        fixedDimensionName = getCurrentDimensionText();
        HudRenderer.isInSettingsScreen = true;
    }

    @Override
    public void renderBackground(GuiGraphics context) {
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
        addModuleSelector(20, 40);
        addSoundSettings(this.width / 2 - 80, 40);
        addPresetControls(this.width - 160, 40);
        addBottomButtons(this.width - 150, this.height - 30);
        addHelpButton(this.width - 24, this.height - 50);

        updateDimensionButtonStates();
        updateWidgetActivation();
    }

    private void updateWidgetActivation() {
        boolean shouldDisable = !isBiomeModule && !selectedDimensionId.isEmpty() && !hasCustomDimensionConfig(selectedDimensionId);

        // 参数切换表选择总维度或单独维度时，禁止播放冷却设置
        boolean cooldownBlocked = !isBiomeModule;
        if (cooldownInput != null) {
            cooldownInput.active = !cooldownBlocked;
            cooldownInput.setEditable(!cooldownBlocked);
        }

        if (!shouldDisable) {
            return;
        }

        for (var child : children()) {
            if (child instanceof AbstractWidget) {
                AbstractWidget clickable = (AbstractWidget) child;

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
        moduleFontBtn = Button.builder(Component.translatable("better-biome-display.module.biome"), b -> switchGlobalModule(ModConfig.ModuleEditor.BIOME))
                .bounds(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(moduleFontBtn);
        allWidgets.add(moduleFontBtn);

        moduleBackgroundBtn = Button.builder(Component.translatable("better-biome-display.module.background"), b -> switchGlobalModule(ModConfig.ModuleEditor.BACKGROUND))
                .bounds(startX + WIDGET_WIDTH + SPACING, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(moduleBackgroundBtn);
        allWidgets.add(moduleBackgroundBtn);

        moduleSoundBtn = Button.builder(Component.translatable("better-biome-display.module.sound"), b -> switchGlobalModule(ModConfig.ModuleEditor.SOUND))
                .bounds(startX + (WIDGET_WIDTH + SPACING) * 2, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(moduleSoundBtn);
        allWidgets.add(moduleSoundBtn);

        // 根据当前模块判断高亮，不依赖按钮文字（避免国际化后文字比较失效）
        for (GuiEventListener e : children()) {
            if (e instanceof Button btn) {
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
        this.presetHelpBtn = Button.builder(Component.literal("?"), b -> {}).bounds(startX - 18, y, 16, WIDGET_HEIGHT).build();
        addRenderableWidget(this.presetHelpBtn);
        allWidgets.add(this.presetHelpBtn);

        this.moduleHelpBtn = Button.builder(Component.literal("?"), b -> {}).bounds(startX - 36, y, 16, WIDGET_HEIGHT).build();
        addRenderableWidget(this.moduleHelpBtn);
        allWidgets.add(this.moduleHelpBtn);

        hideBtn = Button.builder(Component.translatable("better-biome-display.hide_hud"), b -> {
            isInterfaceHidden = !isInterfaceHidden;
            if (!isInterfaceHidden) {
                HudRenderer.stopPreviewAnimation();
                isPreviewHudVisible = true;
                setAllWidgetsEnabled(true);
            } else {
                setAllWidgetsEnabled(false);
            }
            b.setMessage(Component.translatable(isInterfaceHidden ? "better-biome-display.show_hud" : "better-biome-display.hide_hud"));
        }).bounds(startX, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(hideBtn);
        allWidgets.add(hideBtn);

        previewBtn = Button.builder(Component.translatable("better-biome-display.preview_animation"), b -> {
            ModConfig.syncToGlobal();
            isInterfaceHidden = true;
            isPreviewHudVisible = false;
            setAllWidgetsEnabled(false);
            HudRenderer.startPreviewAnimation(() -> {
                isInterfaceHidden = false;
                isPreviewHudVisible = true;
                setAllWidgetsEnabled(true);
                hideBtn.setMessage(Component.translatable("better-biome-display.hide_hud"));
            });
            hideBtn.setMessage(Component.translatable("better-biome-display.show_hud"));
        }).bounds(startX + SMALL_BTN_WIDTH + SPACING, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(previewBtn);
        allWidgets.add(previewBtn);
    }

    private void setAllWidgetsEnabled(boolean enabled) {
        for (GuiEventListener element : allWidgets) {
            if (element instanceof AbstractWidget widget) {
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
        for (GuiEventListener e : allWidgets) {
            if (e instanceof Button btn) {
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
                Component.literal(getDimensionDisplayName(currentSelection)), moduleOptions, option -> {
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
        addRenderableWidget(moduleDropdown);
        allWidgets.add(moduleDropdown);

        addDimensionBtn = Button.builder(Component.translatable("better-biome-display.button.add"), b -> {
            addCustomDimension();
            refreshAllWidgets();
            isPreviewHudVisible = true;
        }).bounds(startX + DROPDOWN_WIDTH + SPACING, y, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addRenderableWidget(addDimensionBtn);
        allWidgets.add(addDimensionBtn);

        deleteDimensionBtn = Button.builder(Component.translatable("better-biome-display.button.delete"), b -> {
            deleteCustomDimension();
            refreshAllWidgets();
            isPreviewHudVisible = true;
        }).bounds(startX + DROPDOWN_WIDTH + SPACING, y + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addRenderableWidget(deleteDimensionBtn);
        allWidgets.add(deleteDimensionBtn);
    }

    private void updateDimensionButtonStates() {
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
            return Component.translatable("better-biome-display.option.biome").getString();
        }
        if ("总维度".equals(dimensionId)) {
            return Component.translatable("better-biome-display.option.overall_dimension").getString();
        }

        // 优先实时翻译，确保不受预设覆盖的 dimensionIdToName 缓存影响，跟随游戏语言显示
        try {
            net.minecraft.resources.ResourceLocation dimId = net.minecraft.resources.ResourceLocation.tryParse(dimensionId);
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
                Component.translatable("better-biome-display.volume", getCurrentVolume()), getCurrentVolume() / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                int volume = Mth.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Component.translatable("better-biome-display.volume", volume));
            }

            @Override
            protected void applyValue() {
                int volume = Mth.clamp((int) (this.value * 100), 0, 100);
                setCurrentVolume(volume);
            }
        };
        volumeSlider.setMessage(Component.translatable("better-biome-display.volume", getCurrentVolume()));
        addRenderableWidget(volumeSlider);
        allWidgets.add(volumeSlider);
        currentY += WIDGET_HEIGHT + SPACING;

        delayInput = new PreciseSliderWidget(startX, currentY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.sound_delay", getCurrentDelay() / 10.0),
                getCurrentDelay() / 50.0, 0, 50) {
            @Override
            protected void updateMessage() {
                int delay = Mth.clamp((int) (this.value * 50), 0, 50);
                this.setMessage(Component.translatable("better-biome-display.sound_delay", delay / 10.0));
            }

            @Override
            protected void applyValue() {
                int delay = Mth.clamp((int) (this.value * 50), 0, 50);
                setCurrentDelay(delay);
            }
        };
        addRenderableWidget(delayInput);
        allWidgets.add(delayInput);
        currentY += WIDGET_HEIGHT + SPACING;

        // 播放冷却文本框（范围0-18000，0.1秒单位，即0-30分钟）
        StringWidget cooldownLabel = new StringWidget(Component.translatable("better-biome-display.sound_cooldown"), font);
        cooldownLabel.setPosition(startX, currentY);
        addRenderableWidget(cooldownLabel);
        allWidgets.add(cooldownLabel);

        cooldownInput = new EditBox(font, startX + 60, currentY, TEXT_FIELD_WIDTH, WIDGET_HEIGHT, Component.literal("")) {
            private boolean bbdDraggingSelection = false;
            private boolean bbdPressDragged = false;
            private boolean bbdLastClickWasDrag = false;
            private boolean bbdSuppressNextFocusLoss = false;
            private long bbdLastClickMs = 0L;
            private int bbdAnchor = 0;

            private int bbdCursorIndexAt(double mouseX) {
                int rel = (int) Math.round(mouseX - this.getX() - 4);
                String text = this.getValue();
                int idx = 0;
                while (idx < text.length()
                        && SoundSettingsScreen.this.font.width(text.substring(0, idx + 1)) <= rel) {
                    idx++;
                }
                return idx;
            }

            @Override
            public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
                if (InputConstants.isKeyDown(Minecraft.getInstance().getWindow().getWindow(), InputConstants.KEY_RETURN)) {
                    validateCooldown();
                    isPreviewHudVisible = true;
                    setFocused(true);
                    return true;
                }
                return super.keyPressed(keyCode, scanCode, modifiers);
            }

            @Override
            public void setFocused(boolean focused) {
                super.setFocused(focused);
                if (focused) {
                    bbdSuppressNextFocusLoss = false;
                    return;
                }
                // 1.20.1/1.21.1 点击"已经聚焦的控件"时，Screen 会先调 setFocused(false) 再 setFocused(true)；
                // 这次"失焦"是点击本身造成的，不能在这里校验/重置文本，否则刚建立的拖选锚点会被清掉
                if (bbdSuppressNextFocusLoss) {
                    bbdSuppressNextFocusLoss = false;
                    return;
                }
                bbdDraggingSelection = false;
                bbdPressDragged = false;
                bbdLastClickWasDrag = false;
                bbdLastClickMs = 0L;
                validateCooldown();
                isPreviewHudVisible = true;
            }

            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                boolean handled = super.mouseClicked(mouseX, mouseY, button);
                if (handled && button == 0) {
                    bbdSuppressNextFocusLoss = true;
                    long now = System.currentTimeMillis();
                    // 只有"上一次点击没有拖动过 + 间隔 <=300ms"才算双击；拖动后的再次点击永远开启新的拖选
                    boolean doubleClick = now - bbdLastClickMs <= 300L
                            && !bbdLastClickWasDrag && this.isFocused();
                    if (doubleClick) {
                        // 双击 = 全选（框内只有数字）
                        this.setHighlightPos(0);
                        this.setCursorPosition(this.getValue().length());
                        bbdAnchor = 0;
                        bbdDraggingSelection = false;
                    } else {
                        bbdDraggingSelection = true;
                        bbdAnchor = this.getCursorPosition();
                        this.setHighlightPos(bbdAnchor);
                        this.setCursorPosition(bbdAnchor);
                    }
                    bbdPressDragged = false;
                    bbdLastClickWasDrag = false;
                    bbdLastClickMs = now;
                }
                return handled;
            }

            @Override
            public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
                if (bbdDraggingSelection && button == 0 && this.isFocused()) {
                    this.setHighlightPos(bbdAnchor);
                    this.setCursorPosition(bbdCursorIndexAt(mouseX));
                    bbdPressDragged = true;
                    bbdLastClickWasDrag = true;
                    return true;
                }
                return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
            }

            @Override
            public boolean mouseReleased(double mouseX, double mouseY, int button) {
                if (button == 0) {
                    if (bbdPressDragged) bbdLastClickWasDrag = true;
                    bbdDraggingSelection = false;
                }
                return super.mouseReleased(mouseX, mouseY, button);
            }
        };

        cooldownInput.setValue(String.valueOf(getCurrentCooldown()));
        cooldownInput.setMaxLength(6);
        cooldownInput.setResponder(text -> {
            String filtered = text.replaceAll("[^0-9]", "");
            if (!filtered.equals(text)) cooldownInput.setValue(filtered);
        });
        addRenderableWidget(cooldownInput);
        allWidgets.add(cooldownInput);
        currentY += WIDGET_HEIGHT + SPACING;

        previewSoundBtn = Button.builder(Component.translatable("better-biome-display.preview_sound"), b -> {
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
                hideBtn.setMessage(Component.translatable("better-biome-display.hide_hud"));
            }, false, null);
            hideBtn.setMessage(Component.translatable("better-biome-display.show_hud"));
        }).bounds(startX, currentY, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(previewSoundBtn);
        allWidgets.add(previewSoundBtn);
    }

    private void addPresetControls(int startX, int y) {
        StringWidget presetLabel = new StringWidget(Component.translatable("better-biome-display.preset"), font);
        presetLabel.setPosition(startX, y);
        addRenderableWidget(presetLabel);
        allWidgets.add(presetLabel);

        Button presetOpenFolderBtn = Button.builder(Component.translatable("better-biome-display.open_folder"), b -> {
            try {
                Minecraft mc = Minecraft.getInstance();
                File presetsDir = new File(mc.gameDirectory, "config/better-biome-display/presets");
                FolderOpener.openFolder(presetsDir);
            } catch (Exception e) {
                System.err.println("[BBD] 打开预设文件夹失败：" + e.getMessage());
            }
        }).bounds(startX + DROPDOWN_WIDTH + SPACING, y, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
        addRenderableWidget(presetOpenFolderBtn);
        allWidgets.add(presetOpenFolderBtn);

        ModConfig.loadPresets();
        List<String> presetNames = new ArrayList<>(ModConfig.presets.keySet());
        java.text.Collator collator = java.text.Collator.getInstance(java.util.Locale.CHINA);
        presetNames.sort(collator);

        String dropdownMessage = ModConfig.currentPresetName.isEmpty() ? Component.translatable("better-biome-display.select_preset").getString() : ModConfig.currentPresetName;

        presetDropdown = new ScrollableDropdownWidget(
                startX, y + WIDGET_HEIGHT + SPACING,
                DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Component.literal(dropdownMessage),
                presetNames,
                selectedPreset -> {
                    if (ModConfig.presets.containsKey(selectedPreset)) {
                        ModConfig.loadPreset(selectedPreset);
                        Minecraft.getInstance().setScreen(this);
                        isPreviewHudVisible = true;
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
        addRenderableWidget(presetDropdown);
        allWidgets.add(presetDropdown);

        Button savePresetBtn = Button.builder(Component.translatable("better-biome-display.save_preset"), b -> {
            String presetName = ModConfig.getNextPresetName();
            ModConfig.saveNewPreset(presetName);
            try {
                Minecraft mc = Minecraft.getInstance();
                File presetsDir = new File(mc.gameDirectory, "config/better-biome-display/presets");
                FolderOpener.openFolder(presetsDir);
            } catch (Exception e) {
                System.err.println("[BBD] 打开预设文件夹失败：" + e.getMessage());
            }
            Minecraft.getInstance().setScreen(this);
        }).bounds(startX + DROPDOWN_WIDTH + SPACING, y + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
        addRenderableWidget(savePresetBtn);
        allWidgets.add(savePresetBtn);

        int btnY = y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING;

        Button exportPresetBtn = Button.builder(Component.translatable("better-biome-display.export_preset"), b -> {
            if (!ModConfig.currentPresetName.isEmpty() && ModConfig.presets.containsKey(ModConfig.currentPresetName)) {
                PresetManager.exportPreset(ModConfig.currentPresetName);
                Minecraft.getInstance().setScreen(this);
            }
        }).bounds(startX, btnY, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addRenderableWidget(exportPresetBtn);
        allWidgets.add(exportPresetBtn);

        Button importPresetBtn = Button.builder(Component.translatable("better-biome-display.import_preset"), b -> {
            PresetManager.importPresets();
            Minecraft.getInstance().setScreen(this);
        }).bounds(startX + SMALL_BTN_WIDTH + 10 + SPACING, btnY, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addRenderableWidget(importPresetBtn);
        allWidgets.add(importPresetBtn);

        Button overwritePresetBtn = Button.builder(Component.translatable("better-biome-display.overwrite_preset"), b -> {
            if (!ModConfig.currentPresetName.isEmpty()) {
                ModConfig.overwritePreset(ModConfig.currentPresetName);
            }
            Minecraft.getInstance().setScreen(this);
        }).bounds(startX + SMALL_BTN_WIDTH + 10 + SPACING + SMALL_BTN_WIDTH + 10 + SPACING, btnY, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
        addRenderableWidget(overwritePresetBtn);
        allWidgets.add(overwritePresetBtn);

        // 音效按钮与背景界面的"自定义图片"按钮垂直对齐（最后的分隔从 SECTION_SPACING=15 改为 10，上移5px）
        int soundY = y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + 10;

        StringWidget soundLabel = new StringWidget(Component.translatable("better-biome-display.sound"), font);
        soundLabel.setPosition(startX, soundY);
        addRenderableWidget(soundLabel);
        allWidgets.add(soundLabel);

        ModConfig.scanSoundFolder();

        List<String> soundOptions = new ArrayList<>();
        soundOptions.add("空");
        soundOptions.addAll(ModConfig.availableSounds);
        if (soundOptions.contains("无")) {
            soundOptions.remove("无");
        }

        String currentSound = getCurrentSound();
        if (!soundOptions.contains(currentSound)) {
            currentSound = "空";
        }

        soundDropdown = new ScrollableDropdownWidget(
                startX, soundY + font.lineHeight + SPACING,
                DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Component.literal(currentSound),
                soundOptions,
                selectedSound -> {
                    LocalLimitNotice.warnSound(selectedSound);
                    setCurrentSound(selectedSound);
                    soundDropdown.setMessage(Component.literal(selectedSound));
                    isPreviewHudVisible = true;
                }
        );
        soundDropdown.setRefreshOptionsCallback(() -> {
            ModConfig.scanSoundFolder();
            List<String> options = new ArrayList<>();
            options.add("空");
            options.addAll(ModConfig.availableSounds);
            options.remove("无");
            return options;
        });
        addRenderableWidget(soundDropdown);
        allWidgets.add(soundDropdown);

        Button openFolderBtn = Button.builder(Component.translatable("better-biome-display.open_folder"), b -> {
            try {
                File soundDir = new File(Minecraft.getInstance().gameDirectory, "config/better-biome-display/sounds/");
                FolderOpener.openFolder(soundDir);
            } catch (Exception e) {
                System.err.println("[BBD] 打开音效文件夹失败: " + e.getMessage());
            }
        }).bounds(startX + DROPDOWN_WIDTH + SPACING, soundY + font.lineHeight + SPACING,
                SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addRenderableWidget(openFolderBtn);
        allWidgets.add(openFolderBtn);
    }

    private void addBottomButtons(int startX, int y) {
        Button cancelBtn = Button.builder(Component.translatable("better-biome-display.button.cancel"), b -> {
            // 取消：还原全部全局配置到本次会话快照
            SettingsEditSession.restoreGlobal();
            this.config = ModConfig.soundDisplayConfig;
            HudRenderer.markConfigDirty();
            SettingsEditSession.end();
            if (cooldownInput != null) cooldownInput.setValue(String.valueOf(getCurrentCooldown()));
            onClose();
        }).bounds(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(cancelBtn);
        allWidgets.add(cancelBtn);

        Button confirmBtn = Button.builder(Component.translatable("better-biome-display.button.confirm"), b -> {
            confirmAndClose();
        }).bounds(startX + WIDGET_WIDTH + SPACING, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(confirmBtn);
        allWidgets.add(confirmBtn);
    }

    // 确认并保存后退出（确认按钮与 ESC 键共用同一逻辑）
    private void confirmAndClose() {
        if (cooldownInput != null) validateCooldown();
        ModConfig.syncToGlobal();
        SettingsEditSession.end();
        onClose();
    }

    // ESC 键：与确认按钮一致，保存后退出
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
            confirmAndClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }



    private void addHelpButton(int x, int y) {
        this.helpBtn = Button.builder(Component.literal("?"), b -> {}).bounds(x, y, 16, WIDGET_HEIGHT).build();
        addRenderableWidget(this.helpBtn);
        allWidgets.add(this.helpBtn);
    }

    private String getCurrentSound() {
        if (isBiomeModule) {
            return config.biomeSound.selectedSound;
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
            config.biomeSound.selectedSound = sound;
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

    private int getCurrentVolume() {
        if (isBiomeModule) {
            return config.biomeSound.volume;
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
            config.biomeSound.volume = volume;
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
            return config.biomeSound.cooldown;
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
            config.biomeSound.cooldown = cooldown;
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
            return config.biomeSound.cooldownEnabled;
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
            config.biomeSound.cooldownEnabled = enabled;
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
            return config.biomeSound.delay;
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
            config.biomeSound.delay = delay;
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
        List<GuiEventListener> childrenCopy = new ArrayList<>(children());
        for (GuiEventListener child : childrenCopy) {
            removeWidget(child);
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
        if (cooldownInput != null) validateCooldown();
        ModConfig.currentGlobalModule = newModule;
        // 切模块 = 新界面，但复用同一个设置会话快照
        SettingsEditSession.markModuleSwitch();
        switch (newModule) {
            case BACKGROUND:
                Minecraft.getInstance().setScreen(new BackgroundSettingsScreen());
                break;
            case SOUND:
                Minecraft.getInstance().setScreen(new SoundSettingsScreen());
                break;
            case BIOME:
                Minecraft.getInstance().setScreen(new BiomeSettingsScreen());
                break;
        }
    }


    @Override
    public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        // 先渲染预览HUD（在最底层）
        if (isPreviewHudVisible && !HudRenderer.isPreviewingAnimation) {
            renderAllModulePreviews(context);
        }

        if (HudRenderer.isPreviewingAnimation) {
            HudRenderer.renderPreviewAnimationOnly(context);
        }

        // 强制刷新顶点消费者，确保HUD预览先被提交到GPU
        context.flush();

        // 再渲染界面控件（在顶层）
        if (!isInterfaceHidden) {
            super.render(context, mouseX, mouseY, delta);

            if (moduleDropdown != null) {
                moduleDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
            if (soundDropdown != null) {
                soundDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
            if (presetDropdown != null) {
                presetDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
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
        for (GuiEventListener e : children()) {
            if (e instanceof Button btn) {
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
        return Component.translatable("better-biome-display.help.sound").getString();
    }

    private String getModuleHelpText() {
        return Component.translatable("better-biome-display.help.module").getString();
    }

    private String getPresetHelpText() {
        return Component.translatable("better-biome-display.help.preset").getString();
    }

    private void renderTooltip(GuiGraphics context, String text, int mouseX, int mouseY) {
        Minecraft mc = Minecraft.getInstance();
        String[] originalLines = text.split("\n");
        
        int screenWidth = mc.getWindow().getGuiScaledWidth();
        int screenHeight = mc.getWindow().getGuiScaledHeight();
        int fontHeight = mc.font.lineHeight;

        int maxLineWidth = 0;
        for (String line : originalLines) {
            int width = mc.font.width(line);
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
            int lineWidth = mc.font.width(line);
            if (lineWidth <= columnWidth) {
                wrappedLines.add(line);
            } else {
                StringBuilder currentLine = new StringBuilder();
                for (int i = 0; i < line.length(); i++) {
                    char c = line.charAt(i);
                    String testLine = currentLine.toString() + c;
                    if (mc.font.width(testLine) > columnWidth && currentLine.length() > 0) {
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

        // 关键：绘制 tooltip 前把下层（设置项）文字刷到屏幕，这样 tooltip 背景就能盖住
        context.flush();

        ImmediateFill.fill(context, tooltipX, tooltipY, tooltipX + totalWidth, tooltipY + totalHeight, 0xFF000000);

        int borderColor = 0xFFFFFFFF;
        ImmediateFill.fill(context, tooltipX, tooltipY, tooltipX + totalWidth, tooltipY + 1, borderColor);
        ImmediateFill.fill(context, tooltipX, tooltipY + totalHeight - 1, tooltipX + totalWidth, tooltipY + totalHeight, borderColor);
        ImmediateFill.fill(context, tooltipX, tooltipY, tooltipX + 1, tooltipY + totalHeight, borderColor);
        ImmediateFill.fill(context, tooltipX + totalWidth - 1, tooltipY, tooltipX + totalWidth, tooltipY + totalHeight, borderColor);

        if (useTwoColumns) {
            int dividerX = tooltipX + columnWidth + 4;
            ImmediateFill.fill(context, dividerX, tooltipY + 4, dividerX + 1, tooltipY + totalHeight - 4, borderColor);
            
            // 关键：背景画完后立即 flush，然后清除 depth buffer
            context.flush();
            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);

            for (int i = 0; i < firstColumnLines.size(); i++) {
                context.drawString(mc.font, firstColumnLines.get(i), tooltipX + 4, tooltipY + 4 + i * fontHeight, 0xFFFFFFFF, false);
            }
            
            int secondColumnX = tooltipX + columnWidth + 8;
            for (int i = 0; i < secondColumnLines.size(); i++) {
                context.drawString(mc.font, secondColumnLines.get(i), secondColumnX, tooltipY + 4 + i * fontHeight, 0xFFFFFFFF, false);
            }
        } else {
            // 关键：背景画完后立即 flush，然后清除 depth buffer
            context.flush();
            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);

            for (int i = 0; i < wrappedLines.size(); i++) {
                context.drawString(mc.font, wrappedLines.get(i), tooltipX + 4, tooltipY + 4 + i * fontHeight, 0xFFFFFFFF, false);
            }
        }
        // 立刻提交 tooltip 批次
        context.flush();
    }

    private void renderAllModulePreviews(GuiGraphics context) {
        int screenCenterX = this.width / 2;
        int screenCenterY = this.height / 2;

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

    private void renderBackgroundPreview(GuiGraphics context, int screenCenterX, int screenCenterY,
                                         Object backgroundConfig, boolean isDimension) {
        int baseX, baseY;
        String selectedImage;
        ModConfig.Stage stage;

        if (backgroundConfig instanceof ModConfig.BiomeBackgroundConfig) {
            ModConfig.BiomeBackgroundConfig config = (ModConfig.BiomeBackgroundConfig) backgroundConfig;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            stage = config.stayStage;
        } else {
            ModConfig.DimensionBackgroundConfig config = (ModConfig.DimensionBackgroundConfig) backgroundConfig;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            stage = config.stayStage;
        }

        float alpha = stage.opacity / 100.0f;
        if (alpha <= 0 || "空".equals(selectedImage)) return;

        int renderX = screenCenterX + baseX + stage.x;
        int renderY = screenCenterY + baseY + stage.y;

        float scaleX = stage.scaleX / 100.0f;
        float scaleY = stage.scaleY / 100.0f;

        ResourceLocation textureId = HudRenderer.getBackgroundTexture(selectedImage);
        if (textureId == null) return;

        try {
            var textureManager = Minecraft.getInstance().getTextureManager();
            var texture = textureManager.getTexture(textureId);
            if (texture instanceof DynamicTexture) {
                NativeImage image = ((DynamicTexture) texture).getPixels();
                if (image != null) {
                    int imageWidth = image.getWidth();
                    int imageHeight = image.getHeight();

                    float drawWidth = imageWidth;
                    float drawHeight = imageHeight;

                    float drawLeft = renderX - drawWidth / 2;
                    float drawTop = renderY - drawHeight / 2;

                    int alphaInt = Math.max(0, Math.min(255, (int)(alpha * 255)));
                    int color = (alphaInt << 24) | 0xFFFFFF;

                    context.pose().pushPose();
                    context.pose().translate(renderX, renderY, 0);
                    context.pose().scale(scaleX, scaleY, 1);
                    context.pose().translate(-renderX, -renderY, 0);

                    float alphaF = ((color >> 24) & 0xFF) / 255.0f;
                    float redF   = ((color >> 16) & 0xFF) / 255.0f;
                    float greenF = ((color >> 8)  & 0xFF) / 255.0f;
                    float blueF  = ( color        & 0xFF) / 255.0f;

                    // 使用 GuiGraphics.drawTexturedQuad（通过 Access Widener）
                    int bx1 = (int) drawLeft;
                    int bx2 = bx1 + (int) drawWidth;
                    int by1 = (int) drawTop;
                    int by2 = by1 + (int) drawHeight;

                    RenderSystem.setShaderColor(redF, greenF, blueF, alphaF);
                    // texW/texH 必须是纹理实际尺寸
                    context.blit(textureId, bx1, by1, 0.0f, 0.0f, bx2 - bx1, by2 - by1, imageWidth, imageHeight);
                    RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

                    context.pose().popPose();
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 渲染背景预览失败：" + e.getMessage());
        }
    }

    private void renderModulePreview(GuiGraphics context, int screenCenterX, int screenCenterY,
                                     Object configObj, Component displayText) {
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
            alpha = Mth.lerp(progress, fromStage.opacity / 100.0f, toStage.opacity / 100.0f);
        } else if (elapsedMs <= fadeInMs + stayMs) {
            fromStage = stayStage;
            toStage = stayStage;
            alpha = stayStage.opacity / 100.0f;
        } else if (elapsedMs <= totalMs) {
            progress = fadeOutMs > 0 ? (float) (elapsedMs - fadeInMs - stayMs) / fadeOutMs : 1.0f;
            fromStage = stayStage;
            toStage = fadeOutStage;
            alpha = Mth.lerp(progress, fromStage.opacity / 100.0f, toStage.opacity / 100.0f);
        } else {
            return;
        }

        ModConfig.Stage currentStage = interpolateStage(fromStage, toStage, progress);
        renderPreviewStage(context, screenCenterX, screenCenterY, baseX, baseY, fontSize,
                shadowEnabled, softShadowEnabled, shadowX, shadowY, currentStage, textAlign,
                outlineWidth, displayText, selectedFont, fontResolution);
    }

    private void renderPreviewStage(GuiGraphics context, int screenCenterX, int screenCenterY,
                                     int baseX, int baseY, int fontSize,
                                     boolean shadowEnabled, boolean softShadowEnabled,
                                     int shadowX, int shadowY, ModConfig.Stage stage,
                                     ModConfig.TextAlign textAlign, int outlineWidth,
                                     Component displayText, String selectedFont, int fontResolution) {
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
            textWidth = font.width(displayText);
            fontHeight = font.lineHeight;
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

        context.pose().pushPose();
        context.pose().translate(pivotX, pivotY, 0);
        context.pose().scale(totalScaleX, totalScaleY, 1);
        context.pose().translate(-pivotX, -pivotY, 0);

        // 柔和阴影
        if (shadowEnabled && alphaInt > 0) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();

            if (softShadowEnabled) {
                int softShadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.25f)));
                int softShadowColor = (softShadowAlphaInt << 24) | 0x000000;
                context.pose().pushPose();
                float softShadowOffsetX = (float) (shadowX + 1) / fontSizeScale / 2.0f;
                float softShadowOffsetY = (float) (shadowY + 1) / fontSizeScale / 2.0f;
                context.pose().translate(softShadowOffsetX, softShadowOffsetY, 0);
                drawPreviewText(context, displayText, drawLeft, drawTop, softShadowColor, outlineWidth, fontSizeScale, selectedFont, fontResolution);
                context.pose().popPose();
                context.flush();
            }

            // 普通阴影
            int shadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            context.pose().pushPose();
            float shadowOffsetX = (float) shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float) shadowY / fontSizeScale / 2.0f;
            context.pose().translate(shadowOffsetX, shadowOffsetY, 0);
            drawPreviewText(context, displayText, drawLeft, drawTop, shadowColor, outlineWidth, fontSizeScale, selectedFont, fontResolution);
            context.pose().popPose();
            context.flush();
        }

        // 主文字
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        drawPreviewText(context, displayText, drawLeft, drawTop, textColor, outlineWidth, fontSizeScale, selectedFont, fontResolution);
        context.flush();

        context.pose().popPose();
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

    private void drawPreviewText(GuiGraphics context, Component text, float x, float y, int color) {
        drawPreviewText(context, text, x, y, color, 0, 1.0f, "默认", 2);
    }

    private void drawPreviewText(GuiGraphics context, Component text, float x, float y, int color, int outlineWidth, float fontSizeScale) {
        drawPreviewText(context, text, x, y, color, outlineWidth, fontSizeScale, "默认", 2);
    }

    private void drawPreviewText(GuiGraphics context, Component text, float x, float y, int color, int outlineWidth, float fontSizeScale,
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
            int a = (color >> 24) & 0xFF;
            int r = (color >> 16) & 0xFF;
            int g = (color >> 8)  & 0xFF;
            int b =  color        & 0xFF;
            RenderSystem.setShaderColor(r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f);
            context.drawString(font, text, (int) x, (int) y, 0xFFFFFFFF, false);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private boolean isMouseOver(int mouseX, int mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }



    private Component getCurrentBiomeText() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return Component.translatable("better-biome-display.unknown_biome");
        }
        net.minecraft.core.BlockPos pos = mc.player.blockPosition();
        var biomeEntry = mc.level.getBiome(pos);
        var biomeKey = biomeEntry.unwrapKey().orElse(null);
        if (biomeKey == null) {
            return Component.translatable("better-biome-display.unknown_biome");
        }
        net.minecraft.resources.ResourceLocation biomeId = biomeKey.location();
        return HudRenderer.getBiomeName(biomeId);
    }

    private Component getCurrentDimensionText() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return Component.translatable("better-biome-display.unknown_dimension");
        }
        var dimensionKey = mc.level.dimension();
        net.minecraft.resources.ResourceLocation dimensionId = dimensionKey.location();
        return HudRenderer.getDimensionName(dimensionId);
    }

    private void validateCooldown() {
        // 总维度/单独维度下禁止播放冷却设置，不应用修改
        if (!isBiomeModule) {
            cooldownInput.setValue(String.valueOf(getCurrentCooldown()));
            return;
        }
        try {
            int val = Integer.parseInt(cooldownInput.getValue());
            val = Math.max(0, Math.min(18000, val));
            setCurrentCooldown(val);
            cooldownInput.setValue(String.valueOf(val));
        } catch (NumberFormatException e) {
            cooldownInput.setValue(String.valueOf(getCurrentCooldown()));
        }
    }

    @Override
    public void onClose() {
        super.onClose();
        HudRenderer.isInSettingsScreen = false;
    }

    private static class PreciseSliderWidget extends AbstractSliderButton {
        // 官方 AbstractSliderButton.TEXTURE 是 private，子类无法访问，这里自行定义
        private static final ResourceLocation SliderTexture = new ResourceLocation("textures/gui/slider.png");
        private final double minValue;
        private final double maxValue;

        public PreciseSliderWidget(int x, int y, int width, int height, Component message, double value, double min, double max) {
            super(x, y, width, height, message, value);
            this.minValue = min;
            this.maxValue = max;
        }

        @Override
        protected void applyValue() {}

        @Override
        protected void updateMessage() {}

        // 重写 1.20.1 的 renderButton，把手柄高度从官方硬编码的 20px 缩小为轨道高度
        // （官方实现手柄为固定 8x20，当 widget 高度 < 20 时手柄会超出轨道）
        @Override
        public void renderWidget(GuiGraphics context, int mouseX, int mouseY, float delta) {
            Minecraft minecraftClient = Minecraft.getInstance();
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, this.alpha);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableDepthTest();
            // 纹理坐标 v 值：轨道(0/20) 与手柄(40/60)，完全复刻官方 getYImage/getTextureV
            int trackV = (this.isFocused() ? 20 : 0);      // 对应 getYImage（聚焦显示高亮轨道）
            int thumbV = (this.isHovered() || this.isFocused()) ? 60 : 40; // 对应 getTextureV（悬停/聚焦显示亮色手柄）
            // 轨道：使用 widget 实际宽高
            context.blitNineSliced(SliderTexture, this.getX(), this.getY(), this.getWidth(), this.getHeight(), 20, 4, 200, 20, 0, trackV);
            // 手柄：宽度保持 8，高度改用 widget 高度，使手柄贴合轨道不再超出
            context.blitNineSliced(SliderTexture, this.getX() + (int) (this.value * (this.width - 8)), this.getY(), 8, this.getHeight(), 20, 4, 200, 20, 0, thumbV);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            int i = this.active ? 16777215 : 10526880;
            this.renderScrollingString(context, minecraftClient.font, 2, i | Mth.ceil(this.alpha * 255.0F) << 24);
        }

        public double getActualValue() {
            return minValue + (maxValue - minValue) * this.value;
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_LEFT) {
                double currentVal = getActualValue();
                double newVal = Math.max(minValue, currentVal - 1);
                this.value = (newVal - minValue) / (maxValue - minValue);
                updateMessage();
                applyValue();
                return true;
            } else if (keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT) {
                double currentVal = getActualValue();
                double newVal = Math.min(maxValue, currentVal + 1);
                this.value = (newVal - minValue) / (maxValue - minValue);
                updateMessage();
                applyValue();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
    }
}
