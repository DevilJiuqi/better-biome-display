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
import net.minecraft.client.gui.components.StringWidget;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

import java.awt.Desktop;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class BackgroundSettingsScreen extends Screen {
    private final List<GuiEventListener> stageWidgets = new ArrayList<>();
    private final List<GuiEventListener> allWidgets = new ArrayList<>();
    private boolean isInterfaceHidden = false;
    private boolean isPreviewHudVisible = true;

    private final Map<String, String> dimensionNameToId = new HashMap<>();

    private final ModConfig.BackgroundDisplayConfig config = ModConfig.backgroundDisplayConfig;

    private static final int WIDGET_WIDTH = 68;
    private static final int WIDGET_HEIGHT = 14;
    private static final int SMALL_BTN_WIDTH = 40;
    private static final int SPACING = 2;
    private static final int DROPDOWN_WIDTH = 74;
    private static final int SECTION_SPACING = 15;

    private int screenCenterX;
    private int screenCenterY;

    private Button hideBtn;
    private Button previewBtn;
    private Button addDimensionBtn;
    private Button deleteDimensionBtn;

    private Button moduleHelpBtn;
    private Button presetHelpBtn;
    private Button helpBtn;

    private ScrollableDropdownWidget moduleDropdown;
    private ScrollableDropdownWidget imageDropdown;
    private ScrollableDropdownWidget presetDropdown;

    private CycleButton<Boolean> cooldownToggle;
    private PreciseSliderWidget cooldownSlider;

    // 顶部模块按钮引用（用于状态判断，避免依赖按钮文字）
    private Button moduleFontBtn;
    private Button moduleBackgroundBtn;
    private Button moduleSoundBtn;

    // 阶段切换按钮引用
    private Button stageFadeInBtn;
    private Button stageStayBtn;
    private Button stageFadeOutBtn;

    private Component fixedBiomeName = Component.translatable("better-biome-display.unknown_biome");
    private Component fixedDimensionName = Component.translatable("better-biome-display.unknown_dimension");

    private boolean isBiomeModule = true;
    private String selectedDimensionId = "";

    private String tooltipText = "";
    private int tooltipX = 0;
    private int tooltipY = 0;
    private boolean showTooltip = false;
    private boolean isTopHelpBtn = false;

    public BackgroundSettingsScreen() {
        super(Component.translatable("better-biome-display.title.background"));
        SettingsEditSession.ensureGlobalSession();
        ModConfig.currentGlobalStage = ModConfig.StageEditor.STAY;
        ModConfig.currentGlobalModule = ModConfig.ModuleEditor.BACKGROUND;
        fixedBiomeName = getCurrentBiomeText();
        fixedDimensionName = getCurrentDimensionText();
        HudRenderer.isInSettingsScreen = true;
    }

    @Override
    public void renderBackground(GuiGraphics context, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    protected void init() {
        // 设置界面/切换模块时保持隐藏标记：旧界面 removed() 会清 false，新界面 init() 必须重新置 true
        HudRenderer.isInSettingsScreen = true;
        super.init();
        screenCenterX = this.width / 2;
        screenCenterY = this.height / 2;
        allWidgets.clear();
        stageWidgets.clear();

        addModuleButtons(20, 10);
        addControlButtons(this.width - 100, 10);
        addModuleSelector(20, 40);
        addBaseSettings(this.width/2 - 80, 40);
        int timeSettingsY = 40 + (WIDGET_HEIGHT + SPACING)*2 + 8;
        addTimeSettings(this.width/2 - 80, timeSettingsY);
        int stageSettingsY = timeSettingsY + (WIDGET_HEIGHT + SPACING)*2 + 8;
        addStageDetailSettings(this.width/2 - 80, stageSettingsY);
        addPresetControls(this.width - 160, 40);
        int imageSettingsY = 40 + font.lineHeight + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SECTION_SPACING;
        addImageSettings(this.width - 160, imageSettingsY);
        addBottomButtons(this.width - 150, this.height - 30);
        addHelpButton(this.width - 24, this.height - 50);
        
        updateStageButtonsActive();
        
        updateWidgetActivation();
    }
    
    private void updateWidgetActivation() {
        boolean shouldDisable = !isBiomeModule && !selectedDimensionId.isEmpty() && !hasCustomDimensionConfig(selectedDimensionId);
        
        if (!shouldDisable) {
            return;
        }
        
        for (var child : children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget) {
                AbstractWidget clickable = (AbstractWidget) child;

                // 永久不禁用的控件：下拉框(切换模块/预设/图片)、添加/删除、三个"?"帮助按钮
                if (child == moduleDropdown || child == addDimensionBtn || child == deleteDimensionBtn ||
                    child == moduleHelpBtn || child == presetHelpBtn || child == helpBtn) {
                    continue;
                }

                String message = clickable.getMessage().getString();
                // 永久不禁用的控件：取消/确认、字体/背景/音效 Tab、隐藏界面/显示界面、预览动画
                if ("取消".equals(message) || "确认".equals(message) ||
                    "字体".equals(message) || "背景".equals(message) || "音效".equals(message) ||
                    "隐藏界面".equals(message) || "显示界面".equals(message) || "预览动画".equals(message)) {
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
                .bounds(startX + (WIDGET_WIDTH + SPACING)*2, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(moduleSoundBtn);
        allWidgets.add(moduleSoundBtn);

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
            updateStageButtonsActive();
            // 修复：显示界面时根据当前维度是否独立配置，恢复正确的按钮启用状态
            updateWidgetActivation();
            // 修复：恢复"添加/删除"按钮的正确启用状态（隐藏再显示后与隐藏前一致）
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

        moduleDropdown = new com.example.darksoulsstylepatch.client.ScrollableDropdownWidget(startX, y, DROPDOWN_WIDTH, WIDGET_HEIGHT,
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

        updateDimensionButtonStates();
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

        List<String> dimensionIds = new ArrayList<>(config.cachedDimensionIds);
        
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
            ResourceLocation dimId = ResourceLocation.tryParse(dimensionId);
            if (dimId != null) {
                return HudRenderer.getDimensionName(dimId).getString();
            }
        } catch (Exception e) {
            // 解析失败时退回缓存
        }

        return config.dimensionIdToName.getOrDefault(dimensionId, dimensionId);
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
        for (ModConfig.CustomDimensionBackground custom : config.customDimensionBackgrounds) {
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

        ModConfig.DimensionBackgroundConfig newConfig = new ModConfig.DimensionBackgroundConfig();
        ModConfig.DimensionBackgroundConfig defaultConfig = config.defaultDimensionBackground;

        newConfig.baseX = defaultConfig.baseX;
        newConfig.baseY = defaultConfig.baseY;
        newConfig.displayDelay = defaultConfig.displayDelay;
        newConfig.cooldown = defaultConfig.cooldown;
        newConfig.cooldownEnabled = defaultConfig.cooldownEnabled;
        newConfig.selectedImage = defaultConfig.selectedImage;

        copyStage(defaultConfig.fadeInStage, newConfig.fadeInStage);
        copyStage(defaultConfig.stayStage, newConfig.stayStage);
        copyStage(defaultConfig.fadeOutStage, newConfig.fadeOutStage);

        config.customDimensionBackgrounds.add(new ModConfig.CustomDimensionBackground(selectedDimensionId, newConfig));
        ModConfig.syncToGlobal();
    }

    private void deleteCustomDimension() {
        // 删除自定义配置后保留当前维度，不自动切回总维度；
        // 由于自定义配置已被删除，界面会自动变为"未添加自定义参数"状态（与音效模块行为一致）
        config.customDimensionBackgrounds.removeIf(custom -> selectedDimensionId.equals(custom.dimensionId));
        ModConfig.syncToGlobal();
    }

    private void copyStage(ModConfig.Stage src, ModConfig.Stage dest) {
        dest.x = src.x;
        dest.y = src.y;
        dest.r = src.r;
        dest.g = src.g;
        dest.b = src.b;
        dest.opacity = src.opacity;
        dest.time = src.time;
        dest.scaleX = src.scaleX;
        dest.scaleY = src.scaleY;
        dest.shadow = src.shadow;
    }

    private void addBaseSettings(int startX, int y) {
        var xSlider = new PreciseSliderWidget(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.literal("X轴位置: " + getCurrentConfig().getBaseX()),
                (getCurrentConfig().getBaseX() + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setBaseX(Mth.clamp((int) (this.value * 1000) - 500, -500, 500));
                this.setMessage(Component.literal("X轴位置: " + getCurrentConfig().getBaseX()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(xSlider);
        allWidgets.add(xSlider);

        var ySlider = new PreciseSliderWidget(startX, y + WIDGET_HEIGHT + SPACING, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.literal("Y轴位置: " + getCurrentConfig().getBaseY()),
                (getCurrentConfig().getBaseY() + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setBaseY(Mth.clamp((int) (this.value * 1000) - 500, -500, 500));
                this.setMessage(Component.literal("Y轴位置: " + getCurrentConfig().getBaseY()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(ySlider);
        allWidgets.add(ySlider);
    }

    private void addTimeSettings(int startX, int y) {
        var delaySlider = new PreciseSliderWidget(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.display_delay", getCurrentConfig().getDisplayDelay() / 10.0),
                getCurrentConfig().getDisplayDelay() / 50.0, 0, 50) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setDisplayDelay(Mth.clamp((int) (this.value * 50), 0, 50));
                this.setMessage(Component.translatable("better-biome-display.display_delay", getCurrentConfig().getDisplayDelay() / 10.0));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(delaySlider);
        allWidgets.add(delaySlider);

        int toggleSize = WIDGET_HEIGHT;
        cooldownToggle = CycleButton.onOffBuilder(getCurrentConfig().isCooldownEnabled())
                .create(startX, y + WIDGET_HEIGHT + SPACING, toggleSize, toggleSize, Component.literal(""), (btn, value) -> {
                    getCurrentConfig().setCooldownEnabled(value);
                    btn.setMessage(Component.translatable(value ? "better-biome-display.on" : "better-biome-display.off"));
                    isPreviewHudVisible = true;
                });
        cooldownToggle.setMessage(Component.translatable(getCurrentConfig().isCooldownEnabled() ? "better-biome-display.on" : "better-biome-display.off"));
        cooldownToggle.active = isBiomeModule;
        addRenderableWidget(cooldownToggle);
        allWidgets.add(cooldownToggle);

        int sliderWidth = WIDGET_WIDTH - toggleSize - SPACING;
        this.cooldownSlider = new PreciseSliderWidget(startX + toggleSize + SPACING, y + WIDGET_HEIGHT + SPACING, sliderWidth, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.display_cooldown", getCurrentConfig().getCooldown() / 10.0),
                getCurrentConfig().getCooldown() / 6000.0, 0, 6000) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setCooldown(Mth.clamp((int) (this.value * 6000), 0, 6000));
                this.setMessage(Component.translatable("better-biome-display.display_cooldown", getCurrentConfig().getCooldown() / 10.0));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        this.cooldownSlider.active = isBiomeModule;
        addRenderableWidget(this.cooldownSlider);
        allWidgets.add(this.cooldownSlider);
    }

    private void addStageDetailSettings(int startX, int y) {
        int curY = y;

        stageFadeInBtn = Button.builder(Component.translatable("better-biome-display.stage.fadein"), b -> switchStage(ModConfig.StageEditor.FADEIN))
                .bounds(startX, curY, WIDGET_WIDTH/3 - 1, WIDGET_HEIGHT).build();
        addRenderableWidget(stageFadeInBtn);
        stageWidgets.add(stageFadeInBtn);
        allWidgets.add(stageFadeInBtn);

        stageStayBtn = Button.builder(Component.translatable("better-biome-display.stage.stay"), b -> switchStage(ModConfig.StageEditor.STAY))
                .bounds(startX + WIDGET_WIDTH/3 + 1, curY, WIDGET_WIDTH/3 - 1, WIDGET_HEIGHT).build();
        addRenderableWidget(stageStayBtn);
        stageWidgets.add(stageStayBtn);
        allWidgets.add(stageStayBtn);

        stageFadeOutBtn = Button.builder(Component.translatable("better-biome-display.stage.fadeout"), b -> switchStage(ModConfig.StageEditor.FADEOUT))
                .bounds(startX + (WIDGET_WIDTH/3)*2 + 2, curY, WIDGET_WIDTH/3 - 1, WIDGET_HEIGHT).build();
        addRenderableWidget(stageFadeOutBtn);
        stageWidgets.add(stageFadeOutBtn);
        allWidgets.add(stageFadeOutBtn);

        updateStageButtonsActive();

        curY += WIDGET_HEIGHT + SPACING;

        var opacitySlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.opacity", getCurrentStage().opacity),
                getCurrentStage().opacity / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                getCurrentStage().opacity = Mth.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Component.translatable("better-biome-display.opacity", getCurrentStage().opacity));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(opacitySlider);
        stageWidgets.add(opacitySlider);
        curY += WIDGET_HEIGHT + SPACING;

        var timeSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.duration", getCurrentStage().time / 10.0),
                getCurrentStage().time / 600.0, 0, 600) {
            @Override
            protected void updateMessage() {
                getCurrentStage().time = Mth.clamp((int) (this.value * 600), 0, 600);
                this.setMessage(Component.translatable("better-biome-display.stage.duration", getCurrentStage().time / 10.0));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(timeSlider);
        stageWidgets.add(timeSlider);
        curY += WIDGET_HEIGHT + SPACING;

        var stageXSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.offset_x", getCurrentStage().x),
                (getCurrentStage().x + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentStage().x = Mth.clamp((int) (this.value * 1000) - 500, -500, 500);
                this.setMessage(Component.translatable("better-biome-display.stage.offset_x", getCurrentStage().x));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(stageXSlider);
        stageWidgets.add(stageXSlider);
        curY += WIDGET_HEIGHT + SPACING;

        var stageYSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.offset_y", getCurrentStage().y),
                (getCurrentStage().y + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentStage().y = Mth.clamp((int) (this.value * 1000) - 500, -500, 500);
                this.setMessage(Component.translatable("better-biome-display.stage.offset_y", getCurrentStage().y));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(stageYSlider);
        stageWidgets.add(stageYSlider);
        curY += WIDGET_HEIGHT + SPACING;

        var stageScaleXSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.scale_x", getCurrentStage().scaleX),
                getCurrentStage().scaleX / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                getCurrentStage().scaleX = Mth.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Component.translatable("better-biome-display.stage.scale_x", getCurrentStage().scaleX));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(stageScaleXSlider);
        stageWidgets.add(stageScaleXSlider);
        curY += WIDGET_HEIGHT + SPACING;

        var stageScaleYSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.scale_y", getCurrentStage().scaleY),
                getCurrentStage().scaleY / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                getCurrentStage().scaleY = Mth.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Component.translatable("better-biome-display.stage.scale_y", getCurrentStage().scaleY));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(stageScaleYSlider);
        stageWidgets.add(stageScaleYSlider);
    }

    private void switchStage(ModConfig.StageEditor newStage) {
        ModConfig.currentGlobalStage = newStage;
        Minecraft.getInstance().setScreen(this);
        isPreviewHudVisible = true;
    }

    private void updateStageButtonsActive() {
        boolean shouldDisable = !isBiomeModule && !selectedDimensionId.isEmpty() && !hasCustomDimensionConfig(selectedDimensionId);
        
        for (GuiEventListener e : stageWidgets) {
            if (e instanceof AbstractWidget clickable) {
                if (shouldDisable) {
                    clickable.active = false;
                    continue;
                }
                
                if (e instanceof Button btn) {
                    if ((ModConfig.currentGlobalStage == ModConfig.StageEditor.FADEIN && btn == stageFadeInBtn) ||
                            (ModConfig.currentGlobalStage == ModConfig.StageEditor.STAY && btn == stageStayBtn) ||
                            (ModConfig.currentGlobalStage == ModConfig.StageEditor.FADEOUT && btn == stageFadeOutBtn)) {
                        btn.active = false;
                    } else {
                        btn.active = true;
                    }
                }
            }
        }
    }

    private void addPresetControls(int startX, int y) {
        StringWidget presetLabel = new StringWidget(Component.translatable("better-biome-display.preset"), font);
        presetLabel.setPosition(startX, y);
        addRenderableWidget(presetLabel);
        allWidgets.add(presetLabel);

        Button openFolderBtn = Button.builder(Component.translatable("better-biome-display.open_folder"), b -> {
            try {
                Minecraft mc = Minecraft.getInstance();
                File presetsDir = new File(mc.gameDirectory, "config/better-biome-display/presets");
                FolderOpener.openFolder(presetsDir);
            } catch (Exception e) {
                System.err.println("[BBD] 打开预设文件夹失败：" + e.getMessage());
            }
        }).bounds(startX + DROPDOWN_WIDTH + SPACING, y, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
        addRenderableWidget(openFolderBtn);
        allWidgets.add(openFolderBtn);

        // 重命名按钮（在"打开文件夹"按钮左边）：进入重命名界面，同步修改预设名与文件名
        Button renamePresetBtn = Button.builder(Component.translatable("better-biome-display.rename_preset"), b -> {
            String cur = ModConfig.currentPresetName;
            if (cur.isEmpty() || !ModConfig.presets.containsKey(cur)) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    mc.player.sendSystemMessage(Component.translatable("better-biome-display.preset.need_select"));
                }
                return;
            }
            String currentName = cur;
            Minecraft.getInstance().setScreen(new PresetNamingScreen(
                    Component.translatable("better-biome-display.rename_preset"), currentName,
                    newName -> {
                        if (ModConfig.renamePreset(currentName, newName) != null) {
                            Minecraft.getInstance().setScreen(this);
                            isPreviewHudVisible = true;
                        } else {
                            Minecraft.getInstance().setScreen(this);
                        }
                    }, this));
        }).bounds(startX + DROPDOWN_WIDTH - SMALL_BTN_WIDTH, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(renamePresetBtn);
        allWidgets.add(renamePresetBtn);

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
            // 保存预设 = 进入命名界面输入名称（文件名即显示名），不再自动打开文件夹
            Minecraft.getInstance().setScreen(new PresetNamingScreen(
                    Component.translatable("better-biome-display.save_preset"),
                    ModConfig.getNextPresetName(),
                    newName -> {
                        ModConfig.saveNewPreset(newName);
                        Minecraft.getInstance().setScreen(this);
                        isPreviewHudVisible = true;
                    }, this));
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
            String cur = ModConfig.currentPresetName;
            if (cur.isEmpty() || !ModConfig.presets.containsKey(cur)) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    mc.player.sendSystemMessage(Component.translatable("better-biome-display.preset.need_select"));
                }
                return;
            }
            String currentName = cur;
            // 覆盖需二次确认，防止误触清掉原预设
            Minecraft.getInstance().setScreen(new PresetConfirmScreen(
                    Component.translatable("better-biome-display.overwrite_preset"),
                    Component.translatable("better-biome-display.preset.overwrite_message", currentName),
                    () -> {
                        ModConfig.overwritePreset(currentName);
                        Minecraft.getInstance().setScreen(this);
                        isPreviewHudVisible = true;
                    }, this));
        }).bounds(startX + SMALL_BTN_WIDTH + 10 + SPACING + SMALL_BTN_WIDTH + 10 + SPACING, btnY, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
        addRenderableWidget(overwritePresetBtn);
        allWidgets.add(overwritePresetBtn);
    }

    // 完全照搬维度模块的addFontSettings，只把"字体"改成"图片"，"默认"改成"空"
    private void addImageSettings(int startX, int y) {
        StringWidget imageLabel = new StringWidget(Component.translatable("better-biome-display.image"), font);
        imageLabel.setPosition(startX, y);
        addRenderableWidget(imageLabel);
        allWidgets.add(imageLabel);

        List<String> images = getAvailableImages();
        String currentImage = getCurrentConfig().getSelectedImage();
        if (!images.contains(currentImage)) {
            currentImage = "空";
        }

        imageDropdown = new ScrollableDropdownWidget(
                startX, y + font.lineHeight + SPACING,
                DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Component.literal(currentImage),
                images,
                selectedImage -> {
                    LocalLimitNotice.warnImage(selectedImage);
                    getCurrentConfig().setSelectedImage(selectedImage);
                    imageDropdown.setMessage(Component.literal(selectedImage));
                    isPreviewHudVisible = true;
                }
        );
        imageDropdown.setRefreshOptionsCallback(() -> getAvailableImages());
        addRenderableWidget(imageDropdown);
        allWidgets.add(imageDropdown);

        Button openFolderBtn = Button.builder(Component.translatable("better-biome-display.open_folder"), b -> {
            try {
                Minecraft mc = Minecraft.getInstance();
                File imageFolder = new File(mc.gameDirectory, "config/better-biome-display/backgrounds/");
                FolderOpener.openFolder(imageFolder);
            } catch (Exception e) {
                System.err.println("[BBD] 打开图片文件夹失败：" + e.getMessage());
            }
        }).bounds(startX + DROPDOWN_WIDTH + SPACING, y + font.lineHeight + SPACING,
                SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addRenderableWidget(openFolderBtn);
        allWidgets.add(openFolderBtn);
    }

    private List<String> getAvailableImages() {
        List<String> images = new ArrayList<>();
        images.add("空");

        try {
            File imageFolder = new File(Minecraft.getInstance().gameDirectory, "config/better-biome-display/backgrounds/");
            if (!imageFolder.exists()) {
                imageFolder.mkdirs();
            }

            File[] imageFiles = imageFolder.listFiles((dir, name) ->
                    name.toLowerCase().endsWith(".png"));

            if (imageFiles != null) {
                for (File file : imageFiles) {
                    String fileName = file.getName();
                    String nameWithoutExt = fileName.substring(0, fileName.lastIndexOf('.'));
                    images.add(nameWithoutExt);
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 扫描图片文件夹失败：" + e.getMessage());
        }

        return images;
    }

    // 完全照搬维度模块的addBottomButtons
    private void addBottomButtons(int startX, int y) {
        Button cancelBtn = Button.builder(Component.translatable("better-biome-display.button.cancel"), b -> {
            // 取消：还原全部全局配置到本次会话快照
            SettingsEditSession.restoreGlobal();
            ModConfig.syncToGlobal();
            SettingsEditSession.end();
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



    private void addHelpButton(int startX, int y) {
        this.helpBtn = Button.builder(Component.literal("?"), b -> {}).bounds(startX, y, 16, WIDGET_HEIGHT).build();
        addRenderableWidget(this.helpBtn);
        allWidgets.add(this.helpBtn);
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
            
            // 在所有控件渲染完成后渲染下拉列表（防止被其他控件遮挡）
            if (moduleDropdown != null) {
                moduleDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
            if (imageDropdown != null) {
                imageDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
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
                        tooltipText = getBackgroundHelpText();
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

    private String getModuleHelpText() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== 参数切换表说明 ===\n");
        sb.append("\n");
        sb.append("【群系】\n");
        sb.append("影响所有群系的显示参数\n");
        sb.append("群系变更时触发显示动画\n");
        sb.append("\n");
        sb.append("【总维度】\n");
        sb.append("影响所有未自定义的维度\n");
        sb.append("维度变更时触发显示动画\n");
        sb.append("\n");
        sb.append("【自定义维度】\n");
        sb.append("★标记的维度为已自定义\n");
        sb.append("独立设置该维度的显示参数\n");
        sb.append("不影响其他维度和总维度设置\n");
        sb.append("\n");
        sb.append("【添加/删除按钮】\n");
        sb.append("添加：为选中维度创建独立配置\n");
        sb.append("删除：移除自定义配置，恢复使用总维度参数\n");
        sb.append("\n");
        sb.append("【切换规则】\n");
        sb.append("群系与维度参数完全独立\n");
        sb.append("修改群系参数不会影响维度\n");
        sb.append("修改总维度不会影响已自定义维度\n");
        return sb.toString();
    }

    private String getPresetHelpText() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== 预设系统说明 ===\n");
        sb.append("\n");
        sb.append("【预设管理】\n");
        sb.append("选择预设：加载保存的配置参数\n");
        sb.append("保存预设：将当前参数保存为新预设\n");
        sb.append("          保存后自动打开文件夹\n");
        sb.append("覆盖预设：将当前参数覆盖到选中的预设\n");
        sb.append("          需要先选择预设再修改参数才能正确覆盖\n");
        sb.append("打开文件夹：打开预设文件所在目录\n");
        sb.append("★修改预设名称：直接修改文件夹中的文件名即可\n");
        sb.append("\n");
        sb.append("【导出预设】\n");
        sb.append("导出当前配置为ZIP打包文件\n");
        sb.append("包含完整参数和所有自定义资源\n");
        sb.append("导出后自动打开文件夹\n");
        sb.append("\n");
        sb.append("【导入预设】\n");
        sb.append("1. 点击导入预设按钮\n");
        sb.append("2. 如未检测到ZIP文件，自动打开文件夹\n");
        sb.append("3. 将ZIP文件放入文件夹后需再次点击\n");
        sb.append("   导入预设按钮才能开始导入\n");
        sb.append("4. 一次最多导入5个预设\n");
        sb.append("5. 超过5个需要导入成功后再次点击\n");
        sb.append("   导入预设按钮继续导入\n");
        sb.append("6. 导入成功后自动删除ZIP文件\n");
        sb.append("7. 路径有同名图片或音效会自动重命名\n");
        sb.append("   并同步修改预设文件内的引用路径\n");
        sb.append("\n");
        sb.append("【提示】\n");
        sb.append("同名字体文件不会重复复制，直接跳过\n");
        return sb.toString();
    }

    private String getBackgroundHelpText() {
        return Component.translatable("better-biome-display.help.background").getString();
    }

    private void refreshAllWidgets() {
        List<GuiEventListener> childrenCopy = new ArrayList<>(children());
        for (GuiEventListener child : childrenCopy) {
            removeWidget(child);
        }
        allWidgets.clear();
        stageWidgets.clear();
        init();
    }

    private ModConfig.IBackgroundConfig getCurrentConfig() {
        if (isBiomeModule) {
            return config.biomeBackground;
        } else if (!selectedDimensionId.isEmpty()) {
            for (ModConfig.CustomDimensionBackground custom : config.customDimensionBackgrounds) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config;
                }
            }
        }
        return config.defaultDimensionBackground;
    }

    private ModConfig.Stage getCurrentStage() {
        ModConfig.IBackgroundConfig currentConfig = getCurrentConfig();
        ModConfig.StageEditor stage = ModConfig.currentGlobalStage;

        if (currentConfig instanceof ModConfig.BiomeBackgroundConfig) {
            ModConfig.BiomeBackgroundConfig cfg = (ModConfig.BiomeBackgroundConfig) currentConfig;
            switch (stage) {
                case FADEIN: return cfg.fadeInStage;
                case STAY: return cfg.stayStage;
                case FADEOUT: return cfg.fadeOutStage;
            }
        } else if (currentConfig instanceof ModConfig.DimensionBackgroundConfig) {
            ModConfig.DimensionBackgroundConfig cfg = (ModConfig.DimensionBackgroundConfig) currentConfig;
            switch (stage) {
                case FADEIN: return cfg.fadeInStage;
                case STAY: return cfg.stayStage;
                case FADEOUT: return cfg.fadeOutStage;
            }
        }
        return new ModConfig.Stage();
    }

    private void renderAllModulePreviews(GuiGraphics context) {
        int screenCenterX = this.width / 2;
        int screenCenterY = this.height / 2;

        ModConfig.DimensionBackgroundConfig dimBgConfig = getDimensionBackgroundConfig(selectedDimensionId);
        renderBackgroundPreview(context, screenCenterX, screenCenterY,
                dimBgConfig, true);
        renderModulePreview(context, screenCenterX, screenCenterY,
                getCurrentDimensionDisplayConfig(), fixedDimensionName);
        renderBackgroundPreview(context, screenCenterX, screenCenterY,
                config.biomeBackground, false);
        renderModulePreview(context, screenCenterX, screenCenterY,
                ModConfig.biomeDisplayConfig, fixedBiomeName);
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
            stage = getStageFromConfig(config);
        } else {
            ModConfig.DimensionBackgroundConfig config = (ModConfig.DimensionBackgroundConfig) backgroundConfig;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            stage = getStageFromConfig(config);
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

                    // 顶点颜色直接编码 RGBA（含 alpha），绕开 1.21.1 setShaderColor+blit 的 alpha 丢失
                    HudRenderer.drawTexturedQuad(context, textureId,
                            bx1, bx2, by1, by2,
                            0,
                            0.0f, 1.0f, 0.0f, 1.0f,
                            redF, greenF, blueF, alphaF);

                    context.pose().popPose();
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 渲染背景预览失败：" + e.getMessage());
        }
    }

    private ModConfig.Stage getStageFromConfig(Object configObj) {
        if (configObj instanceof ModConfig.BiomeBackgroundConfig) {
            ModConfig.BiomeBackgroundConfig config = (ModConfig.BiomeBackgroundConfig) configObj;
            switch (ModConfig.currentGlobalStage) {
                case FADEIN: return config.fadeInStage;
                case STAY: return config.stayStage;
                case FADEOUT: return config.fadeOutStage;
            }
            return config.stayStage;
        } else if (configObj instanceof ModConfig.DimensionBackgroundConfig) {
            ModConfig.DimensionBackgroundConfig config = (ModConfig.DimensionBackgroundConfig) configObj;
            switch (ModConfig.currentGlobalStage) {
                case FADEIN: return config.fadeInStage;
                case STAY: return config.stayStage;
                case FADEOUT: return config.fadeOutStage;
            }
            return config.stayStage;
        }
        return new ModConfig.Stage();
    }

    private ModConfig.DimensionBackgroundConfig getDimensionBackgroundConfig(String dimensionId) {
        for (ModConfig.CustomDimensionBackground custom : config.customDimensionBackgrounds) {
            if (dimensionId.equals(custom.dimensionId)) {
                return custom.config;
            }
        }
        return config.defaultDimensionBackground;
    }

    private ModConfig.DimensionDisplayConfig getCurrentDimensionDisplayConfig() {
        return ModConfig.dimensionDisplayConfig;
    }

    private void renderModulePreview(GuiGraphics context, int screenCenterX, int screenCenterY,
                                     Object configObj, Component displayText) {
        int baseX, baseY, fontSize;
        boolean shadowEnabled, softShadowEnabled;
        int shadowX, shadowY;
        ModConfig.Stage stage;
        String selectedFont;
        int fontResolution;
        int outlineWidth;

        if (configObj instanceof ModConfig.BiomeDisplayConfig) {
            ModConfig.BiomeDisplayConfig config = (ModConfig.BiomeDisplayConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            fontSize = config.fontSize;
            shadowEnabled = config.shadowEnabled;
            softShadowEnabled = config.softShadowEnabled;
            shadowX = config.shadowX;
            shadowY = config.shadowY;
            stage = getTextStageFromConfig(config);
            selectedFont = config.selectedFont;
            fontResolution = config.fontResolution;
            outlineWidth = config.outlineWidth;
        } else {
            ModConfig.DimensionDisplayConfig config = (ModConfig.DimensionDisplayConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            fontSize = config.fontSize;
            shadowEnabled = config.shadowEnabled;
            softShadowEnabled = config.softShadowEnabled;
            shadowX = config.shadowX;
            shadowY = config.shadowY;
            stage = getTextStageFromConfig(config);
            selectedFont = config.selectedFont;
            fontResolution = config.fontResolution;
            outlineWidth = config.outlineWidth;
        }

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

        float textWidth, fontHeight;
        boolean useCustomFont = !"默认".equals(selectedFont);
        if (useCustomFont) {
            HudRenderer.ensureFontLoaded(selectedFont, fontResolution);
            textWidth = HudRenderer.getCustomFontStringWidth(displayText.getString(), 1.0f);
            fontHeight = HudRenderer.getCustomFontHeight();
        } else {
            textWidth = font.width(displayText);
            fontHeight = font.lineHeight;
        }

        float drawLeft = renderX - textWidth / 2.0f;
        float drawTop = renderY;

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
                float softShadowOffsetX = (float)(shadowX + 1) / fontSizeScale / 2.0f;
                float softShadowOffsetY = (float)(shadowY + 1) / fontSizeScale / 2.0f;
                context.pose().translate(softShadowOffsetX, softShadowOffsetY, 0);
                drawPreviewText(context, displayText, drawLeft, drawTop, softShadowColor, outlineWidth, selectedFont, fontResolution);
                context.pose().popPose();
                context.flush();
            }

            // 普通阴影
            int shadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            context.pose().pushPose();
            float shadowOffsetX = (float)shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float)shadowY / fontSizeScale / 2.0f;
            context.pose().translate(shadowOffsetX, shadowOffsetY, 0);
            drawPreviewText(context, displayText, drawLeft, drawTop, shadowColor, outlineWidth, selectedFont, fontResolution);
            context.pose().popPose();
            context.flush();
        }

        // 主文字
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        drawPreviewText(context, displayText, drawLeft, drawTop, textColor, outlineWidth, selectedFont, fontResolution);
        context.flush();
        context.pose().popPose();
    }

    private void drawPreviewText(GuiGraphics context, Component text, float x, float y, int color) {
        String textStr = text.getString();
        Font defaultRenderer = font;
        if (HudRenderer.hasCustomFont()) {
            float extraScale = 1.0f;
            HudRenderer.drawCustomFontString(context, textStr, x, y, color, extraScale);
        } else {
            int a = (color >> 24) & 0xFF;
            int r = (color >> 16) & 0xFF;
            int g = (color >> 8)  & 0xFF;
            int b =  color        & 0xFF;
            RenderSystem.setShaderColor(r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f);
            context.drawString(defaultRenderer, text, (int) x, (int) y, 0xFFFFFFFF, false);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private void drawPreviewText(GuiGraphics context, Component text, float x, float y, int color,
                                 int outlineWidth, String selectedFont, int fontResolution) {
        String textStr = text.getString();
        boolean useCustomFont = !"默认".equals(selectedFont);
        if (useCustomFont && HudRenderer.hasCustomFont()) {
            float extraScale = 1.0f;
            if (outlineWidth > 0) {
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

    private ModConfig.Stage getTextStageFromConfig(Object configObj) {
        if (configObj instanceof ModConfig.BiomeDisplayConfig) {
            ModConfig.BiomeDisplayConfig config = (ModConfig.BiomeDisplayConfig) configObj;
            switch (ModConfig.currentGlobalStage) {
                case FADEIN: return config.fadeInStage;
                case STAY: return config.stayStage;
                case FADEOUT: return config.fadeOutStage;
            }
            return config.stayStage;
        } else {
            ModConfig.DimensionDisplayConfig config = (ModConfig.DimensionDisplayConfig) configObj;
            switch (ModConfig.currentGlobalStage) {
                case FADEIN: return config.fadeInStage;
                case STAY: return config.stayStage;
                case FADEOUT: return config.fadeOutStage;
            }
            return config.stayStage;
        }
    }

    private Component getCurrentBiomeText() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return Component.translatable("better-biome-display.unknown_biome");
        }
        BlockPos pos = mc.player.blockPosition();
        var biomeEntry = mc.level.getBiome(pos);
        var biomeKey = biomeEntry.unwrapKey().orElse(null);
        if (biomeKey == null) {
            return Component.translatable("better-biome-display.unknown_biome");
        }
        ResourceLocation biomeId = biomeKey.location();
        return HudRenderer.getBiomeName(biomeId);
    }

    private Component getCurrentDimensionText() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return Component.translatable("better-biome-display.unknown_dimension");
        }
        var dimensionKey = mc.level.dimension();
        ResourceLocation dimensionId = dimensionKey.location();
        return HudRenderer.getDimensionName(dimensionId);
    }

    @Override
    public void onClose() {
        super.onClose();
        HudRenderer.isInSettingsScreen = false;
        HudRenderer.stopPreviewAnimation();
    }

    @Override
    public void removed() {
        super.removed();
        HudRenderer.isInSettingsScreen = false;
        HudRenderer.stopPreviewAnimation();
    }

    private static void switchGlobalModule(ModConfig.ModuleEditor newModule) {
        ModConfig.currentGlobalStage = ModConfig.StageEditor.STAY;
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


    private static class PreciseSliderWidget extends AbstractSliderButton {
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

        // 说明：1.21.1 原版 AbstractSliderButton 已用 getHeight() 渲染手柄（手柄贴合轨道），
        // 不再需要 1.20.1 的自定义 renderButton/renderWidget，直接使用父类默认渲染即可。
        // 因此删除了此处的 renderWidget 覆盖。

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
        ImmediateFill.fill(context, tooltipX, tooltipY + 1, tooltipX + 1, tooltipY + totalHeight - 1, borderColor);
        ImmediateFill.fill(context, tooltipX + totalWidth - 1, tooltipY + 1, tooltipX + totalWidth, tooltipY + totalHeight - 1, borderColor);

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
}
