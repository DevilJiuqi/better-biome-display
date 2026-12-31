package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.EventHandler;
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
import net.minecraft.client.gui.Font;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import com.mojang.blaze3d.platform.InputConstants;
import java.awt.Desktop;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class BiomeSettingsScreen extends Screen {
    // 控件列表
    private final List<GuiEventListener> stageWidgets = new ArrayList<>();
    private final List<GuiEventListener> allWidgets = new ArrayList<>();
    private EditBox fontSizeInput;
    private boolean isInterfaceHidden = false;
    private boolean isPreviewHudVisible = true;
    // ========== 字体实时监测 ==========
    private long lastFontCheckTime = 0;
    private List<String> lastFontList = new ArrayList<>();
    private static final long FONT_CHECK_INTERVAL = 1000; // 1秒检查一次

    // 字体配置实例
    private final ModConfig.BiomeDisplayConfig config = ModConfig.biomeDisplayConfig;

    // 预览动画结束标记
    private static boolean isPreviewAnimationFinished = false;

    // ========== 控件尺寸常量 ==========
    private static final int WIDGET_WIDTH = 68;
    private static final int WIDGET_HEIGHT = 14;
    private static final int SMALL_BTN_WIDTH = 40;
    private static final int SPACING = 2;
    private static final int TEXT_FIELD_WIDTH = 44;
    private static final int DROPDOWN_WIDTH = 74;
    private static final int SECTION_SPACING = 5;

    // 屏幕坐标
    private int screenCenterX;
    private int screenCenterY;

    // 关键按钮
    private Button hideBtn;
    private Button previewBtn;

    // 自定义下拉框
    private ScrollableDropdownWidget fontDropdown;
    private ScrollableDropdownWidget presetDropdown;
    private ScrollableDropdownWidget moduleDropdown;

    // 冷却开关
    private CycleButton<Boolean> cooldownToggle;
    private PreciseSliderWidget cooldownSlider;

    // 参数切换表相关
    private boolean isBiomeModule = true;
    private String selectedDimensionId = "";
    private Button addDimensionBtn;
    private Button deleteDimensionBtn;

    // 帮助按钮引用
    private Button moduleHelpBtn;
    private Button presetHelpBtn;
    private Button helpBtn;

    // 固定名称（打开界面时的群系名称，不变）
    private Component fixedBiomeName = Component.translatable("better-biome-display.unknown_biome");
    private Component fixedDimensionName = Component.translatable("better-biome-display.unknown_dimension");

    // 顶部模块按钮引用（用于状态判断，避免依赖按钮文字，国际化后文字比较会失效）
    private Button moduleFontBtn;
    private Button moduleBackgroundBtn;
    private Button moduleSoundBtn;

    // 阶段切换按钮引用
    private Button stageFadeInBtn;
    private Button stageStayBtn;
    private Button stageFadeOutBtn;

    // 对齐方式按钮引用
    private Button alignLeftBtn;
    private Button alignCenterBtn;
    private Button alignRightBtn;

    public BiomeSettingsScreen() {
        super(Component.translatable("better-biome-display.title.biome"));
        SettingsEditSession.ensureGlobalSession();
        ModConfig.currentGlobalStage = ModConfig.StageEditor.STAY;
        // ========== 问题1修复：打开界面时强制设置为群系模块 ==========
        ModConfig.currentGlobalModule = ModConfig.ModuleEditor.BIOME;
        fixedBiomeName = getCurrentBiomeText();
        fixedDimensionName = getCurrentDimensionText();
        HudRenderer.isInSettingsScreen = true;
        // ========== 打开设置界面时清空所有队列和动画 ==========
        HudRenderer.stopPreviewAnimation();
        HudRenderer.resetAllStateForSettingsScreen();
        EventHandler.resetAllDebounceState();
        // 初始化字体列表快照
        lastFontList = new ArrayList<>(ModConfig.availableFonts);
    }

    // 深拷贝字体配置的辅助方法
    public static void onPreviewAnimationEnd() {
        isPreviewAnimationFinished = true;
    }

    @Override
    public void renderBackground(GuiGraphics context) {
        // 空实现，全透明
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

        // 1. 顶部模块按钮
        addModuleButtons(20, 10);

        // 2. 隐藏界面 + 预览动画按钮
        addControlButtons(this.width - 100, 10);

        // 3. 参数切换表（群系/总维度/自定义维度）
        addModuleSelector(20, 40);

        // 4. 基础设置（X/Y）- 在参数切换表下面
        int baseSettingsY = 40 + (WIDGET_HEIGHT + SPACING)*2;
        addBaseSettings(20, baseSettingsY);

        // 5. 时间设置 - 紧挨着基础设置
        int timeSettingsY = baseSettingsY + (WIDGET_HEIGHT + SPACING)*2;
        addTimeSettings(20, timeSettingsY);

        // 6. 阴影设置 - 紧挨着时间设置
        int shadowSettingsY = timeSettingsY + (WIDGET_HEIGHT + SPACING)*2;
        addShadowSettings(20, shadowSettingsY);

        // 7. 阶段详细设置
        addStageDetailSettings(this.width/2 - 80, 40);

        // 8. 预设管理
        addPresetControls(this.width - 160, 40);

        // 9. 字体设置
        // 字体按钮与背景界面的"自定义图片"按钮垂直对齐（SECTION_SPACING 用 15 与图片界面一致）
        int fontSettingsY = 40 + font.lineHeight + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + 15;
        addFontSettings(this.width - 160, fontSettingsY);

        // 10. 底部确认/取消按钮
        addBottomButtons(this.width - 150, this.height - 30);
        
        // 11. 帮助按钮
        addHelpButton(this.width - 24, this.height - 50);
        
        updateWidgetActivation();
    }

    // ========== 1. 顶部模块按钮 ==========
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
    
    private void updateWidgetActivation() {
        boolean shouldDisable = !isBiomeModule && !selectedDimensionId.isEmpty() && !hasCustomDimensionConfig(selectedDimensionId);
        
        if (!shouldDisable) {
            return;
        }
        
        for (var child : children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget) {
                AbstractWidget clickable = (AbstractWidget) child;

                // 永久不禁用的控件：下拉框(切换模块/预设/字体)、添加/删除、三个"?"帮助按钮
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
    
    // ========== 问题4修复：刷新模块按钮激活状态 ==========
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

    // ========== 参数切换表方法 ==========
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
            
            // 跳过原版三个维度，已经手动添加了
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

        chineseDimensions.sort(collator);
        englishDimensions.sort(String.CASE_INSENSITIVE_ORDER);
        
        options.addAll(overworldList);
        options.addAll(theEndList);
        options.addAll(theNetherList);
        options.addAll(chineseDimensions);
        options.addAll(englishDimensions);
        
        return options;
    }

    private String getDimensionDisplayName(String dimensionId) {
        if ("群系".equals(dimensionId)) return Component.translatable("better-biome-display.option.biome").getString();
        if ("总维度".equals(dimensionId)) return Component.translatable("better-biome-display.option.overall_dimension").getString();

        // 优先实时翻译，确保不受预设覆盖的 dimensionIdToName 缓存影响，跟随游戏语言显示
        try {
            net.minecraft.resources.ResourceLocation dimId = net.minecraft.resources.ResourceLocation.tryParse(dimensionId);
            if (dimId != null) {
                return com.example.darksoulsstylepatch.client.HudRenderer.getDimensionName(dimId).getString();
            }
        } catch (Exception e) {
            // 解析失败时退回缓存
        }

        String mappedName = ModConfig.backgroundDisplayConfig.dimensionIdToName.get(dimensionId);
        if (mappedName != null) {
            return mappedName;
        }
        
        try {
            String[] parts = dimensionId.split(":", 2);
            net.minecraft.resources.ResourceLocation id = parts.length == 2 
                ? new net.minecraft.resources.ResourceLocation(parts[0], parts[1]) 
                : new net.minecraft.resources.ResourceLocation("minecraft", parts[0]);
            String translationKey = "dimension." + id.getNamespace() + "." + id.getPath();
            Component translated = Component.translatable(translationKey);
            if (!translated.getString().equals(translationKey)) {
                return translated.getString();
            }
        } catch (Exception e) {
        }
        
        return dimensionId;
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
        for (var custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
            if (dimensionId.equals(custom.dimensionId)) {
                return true;
            }
        }
        return false;
    }

    private void addCustomDimension() {
        ModConfig.DimensionDisplayConfig.CustomDimensionConfig custom = new ModConfig.DimensionDisplayConfig.CustomDimensionConfig();
        custom.dimensionId = selectedDimensionId;
        custom.config = ModConfig.copyDimensionConfig(ModConfig.dimensionDisplayConfig);
        ModConfig.dimensionDisplayConfig.customDimensionConfigs.add(custom);
        ModConfig.syncToGlobal();
        HudRenderer.clearDimensionDisplayConfigCache();
        HudRenderer.invalidateFontState();
    }

    private void deleteCustomDimension() {
        // 删除自定义配置后保留当前维度，不自动切回总维度；
        // 由于自定义配置已被删除，界面会自动变为"未添加自定义参数"状态（与音效模块行为一致）
        ModConfig.dimensionDisplayConfig.customDimensionConfigs.removeIf(c -> c.dimensionId.equals(selectedDimensionId));
        ModConfig.syncToGlobal();
        HudRenderer.clearDimensionDisplayConfigCache();
        HudRenderer.invalidateFontState();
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

    private ModConfig.IDisplayConfig getCurrentConfig() {
        if (isBiomeModule) {
            return ModConfig.biomeDisplayConfig;
        } else if (!selectedDimensionId.isEmpty()) {
            for (var custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config;
                }
            }
        }
        return ModConfig.dimensionDisplayConfig;
    }

    // ========== 模块切换方法 ==========
    private void switchGlobalModule(ModConfig.ModuleEditor newModule) {
        if (fontSizeInput != null) validateFontSize();
        ModConfig.currentGlobalModule = newModule;
        // 切模块 = 新界面，但仍复用同一个设置会话快照（保留未保存改动 / 取消时全量回退）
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


    // 2. 隐藏界面 + 预览动画按钮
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
            validateFontSize();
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
            updateAlignButtonsActive();
            // 修复：显示界面时，根据当前维度是否有自定义配置，重新计算并恢复正确的按钮启用状态
            // （之前未调此方法会导致选中"无自定义参数维度"时本应灰色的按钮被错误启用）
            updateWidgetActivation();
            // 修复：恢复"添加/删除"按钮的正确启用状态（隐藏再显示后与隐藏前一致）
            updateDimensionButtonStates();
        }
    }

    // 3. 基础设置：X/Y轴
    private void addBaseSettings(int startX, int y) {
        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        PreciseSliderWidget xSlider = new PreciseSliderWidget(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.pos.x", currentConfig.getBaseX()), (currentConfig.getBaseX() + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setBaseX(Mth.clamp((int) (this.value * 1000) - 500, -500, 500));
                this.setMessage(Component.translatable("better-biome-display.pos.x", getCurrentConfig().getBaseX()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(xSlider);
        allWidgets.add(xSlider);

        PreciseSliderWidget ySlider = new PreciseSliderWidget(startX, y + WIDGET_HEIGHT + SPACING, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.pos.y", currentConfig.getBaseY()), (currentConfig.getBaseY() + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setBaseY(Mth.clamp((int) (this.value * 1000) - 500, -500, 500));
                this.setMessage(Component.translatable("better-biome-display.pos.y", getCurrentConfig().getBaseY()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(ySlider);
        allWidgets.add(ySlider);
    }

    // 4. 时间设置
    private void addTimeSettings(int startX, int y) {
        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        PreciseSliderWidget delaySlider = new PreciseSliderWidget(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.display_delay", currentConfig.getDisplayDelay() / 10.0), currentConfig.getDisplayDelay() / 50.0, 0, 50) {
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
        cooldownToggle = CycleButton.onOffBuilder(currentConfig.isCooldownEnabled())
                .create(startX, y + WIDGET_HEIGHT + SPACING, toggleSize, toggleSize, Component.literal(""), (btn, value) -> {
                    getCurrentConfig().setCooldownEnabled(value);
                    btn.setMessage(Component.translatable(value ? "better-biome-display.on" : "better-biome-display.off"));
                    ModConfig.syncToGlobal();
                    isPreviewHudVisible = true;
                });
        cooldownToggle.setMessage(Component.translatable(currentConfig.isCooldownEnabled() ? "better-biome-display.on" : "better-biome-display.off"));
        cooldownToggle.active = isBiomeModule;
        addRenderableWidget(cooldownToggle);
        allWidgets.add(cooldownToggle);

        int sliderWidth = WIDGET_WIDTH - toggleSize - SPACING;
        this.cooldownSlider = new PreciseSliderWidget(startX + toggleSize + SPACING, y + WIDGET_HEIGHT + SPACING, sliderWidth, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.display_cooldown", currentConfig.getCooldown() / 10.0), currentConfig.getCooldown() / 6000.0, 0, 6000) {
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

    // 5. 阴影设置
    private void addShadowSettings(int startX, int y) {
        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        StringWidget fontSizeLabel = new StringWidget(Component.translatable("better-biome-display.font_size"), font);
        fontSizeLabel.setPosition(startX, y);
        addRenderableWidget(fontSizeLabel);
        allWidgets.add(fontSizeLabel);

        fontSizeInput = new EditBox(font, startX + 60, y, TEXT_FIELD_WIDTH, WIDGET_HEIGHT, Component.translatable("better-biome-display.font_size")) {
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
                        && BiomeSettingsScreen.this.font.width(text.substring(0, idx + 1)) <= rel) {
                    idx++;
                }
                return idx;
            }

            @Override
            public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
                if (InputConstants.isKeyDown(Minecraft.getInstance().getWindow().getWindow(), InputConstants.KEY_RETURN)) {
                    validateFontSize();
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
                validateFontSize();
                isPreviewHudVisible = true;
            }
            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                boolean handled = super.mouseClicked(mouseX, mouseY, button);
                if (handled && button == 0) {
                    bbdSuppressNextFocusLoss = true;
                    long now = System.currentTimeMillis();
                    // 只有"上一次点击没有拖动过 + 间隔 ≤300ms"才算双击；拖动后的再次点击永远开启新的拖选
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

        fontSizeInput.setValue(String.valueOf(currentConfig.getFontSize()));
        fontSizeInput.setMaxLength(4);
        fontSizeInput.setResponder(text -> {
            String filtered = text.replaceAll("[^0-9]", "");
            if (!filtered.equals(text)) fontSizeInput.setValue(filtered);
        });
        addRenderableWidget(fontSizeInput);
        allWidgets.add(fontSizeInput);

        CycleButton<Boolean> shadowToggle = CycleButton.onOffBuilder(currentConfig.isShadowEnabled())
                .create(startX, y + WIDGET_HEIGHT + SPACING, WIDGET_WIDTH, WIDGET_HEIGHT, Component.literal(""), (btn, value) -> {
                    getCurrentConfig().setShadowEnabled(value);
                    btn.setMessage(Component.translatable("better-biome-display.shadow_toggle",
                            value ? Component.translatable("better-biome-display.on") : Component.translatable("better-biome-display.off")));
                    isPreviewHudVisible = true;
                });
        shadowToggle.setMessage(Component.translatable("better-biome-display.shadow_toggle",
                currentConfig.isShadowEnabled() ? Component.translatable("better-biome-display.on") : Component.translatable("better-biome-display.off")));
        addRenderableWidget(shadowToggle);
        allWidgets.add(shadowToggle);

        CycleButton<Boolean> softShadowToggle = CycleButton.onOffBuilder(currentConfig.isSoftShadowEnabled())
                .create(startX, y + (WIDGET_HEIGHT + SPACING)*2, WIDGET_WIDTH, WIDGET_HEIGHT, Component.literal(""), (btn, value) -> {
                    getCurrentConfig().setSoftShadowEnabled(value);
                    btn.setMessage(Component.translatable("better-biome-display.soft_shadow",
                            value ? Component.translatable("better-biome-display.on") : Component.translatable("better-biome-display.off")));
                    isPreviewHudVisible = true;
                });
        softShadowToggle.setMessage(Component.translatable("better-biome-display.soft_shadow",
                currentConfig.isSoftShadowEnabled() ? Component.translatable("better-biome-display.on") : Component.translatable("better-biome-display.off")));
        addRenderableWidget(softShadowToggle);
        allWidgets.add(softShadowToggle);

        PreciseSliderWidget shadowXSlider = new PreciseSliderWidget(startX, y + (WIDGET_HEIGHT + SPACING)*3, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.shadow_x", currentConfig.getShadowX()), (currentConfig.getShadowX() + 10) / 20.0, -10, 10) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setShadowX(Mth.clamp((int) (this.value * 20) - 10, -10, 10));
                this.setMessage(Component.translatable("better-biome-display.shadow_x", getCurrentConfig().getShadowX()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(shadowXSlider);
        allWidgets.add(shadowXSlider);

        PreciseSliderWidget shadowYSlider = new PreciseSliderWidget(startX, y + (WIDGET_HEIGHT + SPACING)*4, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.shadow_y", currentConfig.getShadowY()), (currentConfig.getShadowY() + 10) / 20.0, -10, 10) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setShadowY(Mth.clamp((int) (this.value * 20) - 10, -10, 10));
                this.setMessage(Component.translatable("better-biome-display.shadow_y", getCurrentConfig().getShadowY()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(shadowYSlider);
        allWidgets.add(shadowYSlider);

        // ========== 字体清晰度（根据当前模块使用不同的字体配置） ==========
        PreciseSliderWidget fontResolutionSlider = new PreciseSliderWidget(startX, y + (WIDGET_HEIGHT + SPACING)*5, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.font_resolution", getCurrentModuleFontResolution()),
                (getCurrentModuleFontResolution() - 1) / 19.0, 1, 20) {
            @Override
            protected void updateMessage() {
                int resolution = Mth.clamp((int) (this.value * 19) + 1, 1, 20);
                setCurrentModuleFontResolution(resolution);
                this.setMessage(Component.translatable("better-biome-display.font_resolution", resolution));
                isPreviewHudVisible = true;
                // 拖动防高频：拖动中冻结，停稳 250ms 后只重载一次
                HudRenderer.requestFontReloadAfterStop();
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(fontResolutionSlider);
        allWidgets.add(fontResolutionSlider);
    }

    // 6. 阶段详细设置
    private void addStageDetailSettings(int startX, int y) {
        // 阶段切换按钮（淡入/显示/淡出）- 小按钮尺寸 40px宽
        stageFadeInBtn = Button.builder(Component.translatable("better-biome-display.stage.fadein"), b -> switchStage(ModConfig.StageEditor.FADEIN))
                .bounds(startX, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(stageFadeInBtn);
        stageWidgets.add(stageFadeInBtn);
        allWidgets.add(stageFadeInBtn);

        stageStayBtn = Button.builder(Component.translatable("better-biome-display.stage.stay"), b -> switchStage(ModConfig.StageEditor.STAY))
                .bounds(startX + SMALL_BTN_WIDTH + SPACING, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(stageStayBtn);
        stageWidgets.add(stageStayBtn);
        allWidgets.add(stageStayBtn);

        stageFadeOutBtn = Button.builder(Component.translatable("better-biome-display.stage.fadeout"), b -> switchStage(ModConfig.StageEditor.FADEOUT))
                .bounds(startX + (SMALL_BTN_WIDTH + SPACING)*2, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(stageFadeOutBtn);
        stageWidgets.add(stageFadeOutBtn);
        allWidgets.add(stageFadeOutBtn);

        // 设置当前阶段按钮状态
        updateStageButtonsActive();

        // 阶段参数控件
        ModConfig.Stage currentStage = getCurrentStageConfig();
        int curY = y + WIDGET_HEIGHT + SPACING;

        // 阶段时间
        PreciseSliderWidget timeSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.time", currentStage.time / 10.0),
                currentStage.time / 300.0, 0, 300) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.time = Mth.clamp((int) (this.value * 300), 0, 300);
                this.setMessage(Component.translatable("better-biome-display.stage.time", stage.time / 10.0));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(timeSlider);
        allWidgets.add(timeSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 阶段X轴偏移
        PreciseSliderWidget stageXSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.offset_x", currentStage.x),
                (currentStage.x + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.x = Mth.clamp((int) (this.value * 1000) - 500, -500, 500);
                this.setMessage(Component.translatable("better-biome-display.stage.offset_x", stage.x));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(stageXSlider);
        allWidgets.add(stageXSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 阶段Y轴偏移
        PreciseSliderWidget stageYSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.offset_y", currentStage.y),
                (currentStage.y + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.y = Mth.clamp((int) (this.value * 1000) - 500, -500, 500);
                this.setMessage(Component.translatable("better-biome-display.stage.offset_y", stage.y));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(stageYSlider);
        allWidgets.add(stageYSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 阶段X轴缩放
        PreciseSliderWidget stageScaleXSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.scale_x", currentStage.scaleX),
                currentStage.scaleX / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.scaleX = Mth.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Component.translatable("better-biome-display.stage.scale_x", stage.scaleX));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(stageScaleXSlider);
        allWidgets.add(stageScaleXSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 阶段Y轴缩放
        PreciseSliderWidget stageScaleYSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.stage.scale_y", currentStage.scaleY),
                currentStage.scaleY / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.scaleY = Mth.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Component.translatable("better-biome-display.stage.scale_y", stage.scaleY));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(stageScaleYSlider);
        allWidgets.add(stageScaleYSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 颜色R
        PreciseSliderWidget rSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.color.red", currentStage.r),
                currentStage.r / 255.0, 0, 255) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.r = Mth.clamp((int) (this.value * 255), 0, 255);
                this.setMessage(Component.translatable("better-biome-display.color.red", stage.r));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(rSlider);
        allWidgets.add(rSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 颜色G
        PreciseSliderWidget gSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.color.green", currentStage.g),
                currentStage.g / 255.0, 0, 255) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.g = Mth.clamp((int) (this.value * 255), 0, 255);
                this.setMessage(Component.translatable("better-biome-display.color.green", stage.g));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(gSlider);
        allWidgets.add(gSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 颜色B
        PreciseSliderWidget bSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.color.blue", currentStage.b),
                currentStage.b / 255.0, 0, 255) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.b = Mth.clamp((int) (this.value * 255), 0, 255);
                this.setMessage(Component.translatable("better-biome-display.color.blue", stage.b));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(bSlider);
        allWidgets.add(bSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 不透明度
        PreciseSliderWidget opacitySlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.opacity", currentStage.opacity),
                currentStage.opacity / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.opacity = Mth.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Component.translatable("better-biome-display.opacity", stage.opacity));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(opacitySlider);
        allWidgets.add(opacitySlider);
    }

    // 获取当前阶段的配置（群系模块的）
    private ModConfig.Stage getCurrentStageConfig() {
        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        switch (ModConfig.currentGlobalStage) {
            case FADEIN: return currentConfig.getFadeInStage();
            case STAY: return currentConfig.getStayStage();
            case FADEOUT: return currentConfig.getFadeOutStage();
        }
        return currentConfig.getStayStage();
    }

    // 切换全局阶段（所有模块的预览一起变）
    private void switchStage(ModConfig.StageEditor newStage) {
        ModConfig.currentGlobalStage = newStage;
        // 重新初始化界面，更新所有控件的值
        Minecraft.getInstance().setScreen(this);
        isPreviewHudVisible = true;
    }

    // 更新阶段按钮激活状态
    private void updateStageButtonsActive() {
        for (GuiEventListener e : stageWidgets) {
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

    private void addHelpButton(int startX, int y) {
        this.helpBtn = Button.builder(Component.literal("?"), b -> {}).bounds(startX, y, 16, WIDGET_HEIGHT).build();
        addRenderableWidget(this.helpBtn);
        allWidgets.add(this.helpBtn);
    }

    // 7. 预设管理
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

    // 8. 字体设置（根据当前模块使用不同的字体配置）
    private void addFontSettings(int startX, int y) {
        StringWidget fontLabel = new StringWidget(Component.translatable("better-biome-display.font"), font);
        fontLabel.setPosition(startX, y);
        addRenderableWidget(fontLabel);
        allWidgets.add(fontLabel);

        List<String> fontOptions = ModConfig.availableFonts;
        fontDropdown = new ScrollableDropdownWidget(
                startX, y + font.lineHeight + SPACING,
                DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Component.literal(getCurrentModuleFont()),
                fontOptions,
                selectedFont -> {
                    LocalLimitNotice.warnFont(selectedFont);
                    HudRenderer.clearFontFailuresFor(selectedFont);
                    setCurrentModuleFont(selectedFont);
                    fontDropdown.setMessage(Component.literal(selectedFont));
                    isPreviewHudVisible = true;
                    HudRenderer.reloadCustomFont();
                }
        );
        fontDropdown.setRefreshOptionsCallback(() -> {
            ModConfig.scanFontFolder();
            return new ArrayList<>(ModConfig.availableFonts);
        });
        addRenderableWidget(fontDropdown);
        allWidgets.add(fontDropdown);

        // 打开文件夹按钮（在下拉框右边）
        Button openFolderBtn = Button.builder(Component.translatable("better-biome-display.open_folder"), b -> {
            try {
                Minecraft mc = Minecraft.getInstance();
                File fontFolder = new File(mc.gameDirectory, "config/better-biome-display/fonts/");
                FolderOpener.openFolder(fontFolder);
            } catch (Exception e) {
                System.err.println("[BBD] 打开字体文件夹失败：" + e.getMessage());
            }
        }).bounds(startX + DROPDOWN_WIDTH + SPACING, y + font.lineHeight + SPACING,
                SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addRenderableWidget(openFolderBtn);
        allWidgets.add(openFolderBtn);

        int alignY = y + font.lineHeight + SPACING + WIDGET_HEIGHT + SPACING;

        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        alignLeftBtn = Button.builder(Component.translatable("better-biome-display.align.left"), b -> {
            getCurrentConfig().setTextAlign(ModConfig.TextAlign.LEFT);
            updateAlignButtonsActive();
            isPreviewHudVisible = true;
        }).bounds(startX, alignY, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(alignLeftBtn);
        allWidgets.add(alignLeftBtn);
        stageWidgets.add(alignLeftBtn);

        alignCenterBtn = Button.builder(Component.translatable("better-biome-display.align.center"), b -> {
            getCurrentConfig().setTextAlign(ModConfig.TextAlign.CENTER);
            updateAlignButtonsActive();
            isPreviewHudVisible = true;
        }).bounds(startX + SMALL_BTN_WIDTH + SPACING, alignY, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(alignCenterBtn);
        allWidgets.add(alignCenterBtn);
        stageWidgets.add(alignCenterBtn);

        alignRightBtn = Button.builder(Component.translatable("better-biome-display.align.right"), b -> {
            getCurrentConfig().setTextAlign(ModConfig.TextAlign.RIGHT);
            updateAlignButtonsActive();
            isPreviewHudVisible = true;
        }).bounds(startX + (SMALL_BTN_WIDTH + SPACING)*2, alignY, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(alignRightBtn);
        allWidgets.add(alignRightBtn);
        stageWidgets.add(alignRightBtn);

        updateAlignButtonsActive();

        int outlineY = alignY + WIDGET_HEIGHT + SPACING;
        PreciseSliderWidget outlineSlider = new PreciseSliderWidget(startX, outlineY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Component.translatable("better-biome-display.outline_width", currentConfig.getOutlineWidth()),
                currentConfig.getOutlineWidth() / 10.0, 0, 10) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setOutlineWidth(Mth.clamp((int) (this.value * 10), 0, 10));
                this.setMessage(Component.translatable("better-biome-display.outline_width", getCurrentConfig().getOutlineWidth()));
                isPreviewHudVisible = true;
                // 拖动防高频：拖动中冻结，停稳 250ms 后只重载一次
                HudRenderer.requestFontReloadAfterStop();
            }
            @Override
            protected void applyValue() {}
        };
        addRenderableWidget(outlineSlider);
        allWidgets.add(outlineSlider);

        int f1Y = outlineY + WIDGET_HEIGHT + SPACING;
        CycleButton<Boolean> f1Toggle = CycleButton.onOffBuilder(ModConfig.hideHudOnF1)
                .create(startX, f1Y, WIDGET_WIDTH, WIDGET_HEIGHT, Component.literal(""), (btn, value) -> {
                    ModConfig.hideHudOnF1 = value;
                    btn.setMessage(Component.translatable(value ? "better-biome-display.f1_hide" : "better-biome-display.f1_show"));
                    isPreviewHudVisible = true;
                    ModConfig.syncToGlobal();
                });
        f1Toggle.setMessage(Component.translatable(ModConfig.hideHudOnF1 ? "better-biome-display.f1_hide" : "better-biome-display.f1_show"));
        addRenderableWidget(f1Toggle);
        allWidgets.add(f1Toggle);
    }

    private void updateAlignButtonsActive() {
        for (GuiEventListener e : stageWidgets) {
            if (e instanceof Button btn) {
                ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
                if ((currentConfig.getTextAlign() == ModConfig.TextAlign.LEFT && btn == alignLeftBtn) ||
                        (currentConfig.getTextAlign() == ModConfig.TextAlign.CENTER && btn == alignCenterBtn) ||
                        (currentConfig.getTextAlign() == ModConfig.TextAlign.RIGHT && btn == alignRightBtn)) {
                    btn.active = false;
                } else if (btn == alignLeftBtn || btn == alignCenterBtn || btn == alignRightBtn) {
                    btn.active = true;
                }
            }
        }
    }

    // 9. 底部确认/取消按钮
    private void addBottomButtons(int startX, int y) {
        Button cancelBtn = Button.builder(Component.translatable("better-biome-display.button.cancel"), b -> {
            // 取消：还原全部全局配置到本次会话快照
            SettingsEditSession.restoreGlobal();
            HudRenderer.reloadCustomFont();
            ModConfig.syncToGlobal();
            SettingsEditSession.end();
            if (fontSizeInput != null) fontSizeInput.setValue(String.valueOf(getCurrentConfig().getFontSize()));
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
        if (fontSizeInput != null) validateFontSize();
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



    // 验证字号输入
    private void validateFontSize() {
        try {
            int size = Integer.parseInt(fontSizeInput.getValue());
            size = Math.max(0, Math.min(1000, size));
            getCurrentConfig().setFontSize(size);
            fontSizeInput.setValue(String.valueOf(size));
        } catch (NumberFormatException e) {
            fontSizeInput.setValue(String.valueOf(getCurrentConfig().getFontSize()));
        }
    }

    // 获取当前模块的字体名称
    private String getCurrentModuleFont() {
        if (isBiomeModule) {
            return ModConfig.biomeDisplayConfig.selectedFont;
        } else if (!selectedDimensionId.isEmpty()) {
            for (var custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config.selectedFont;
                }
            }
        }
        return ModConfig.dimensionDisplayConfig.selectedFont;
    }

    // 设置当前模块的字体名称
    private void setCurrentModuleFont(String fontName) {
        // 同步更新全局字体配置
        ModConfig.fontConfig.selectedFont = fontName;
        
        if (isBiomeModule) {
            ModConfig.biomeDisplayConfig.selectedFont = fontName;
        } else if (!selectedDimensionId.isEmpty()) {
            for (var custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.selectedFont = fontName;
                    return;
                }
            }
        } else {
            ModConfig.dimensionDisplayConfig.selectedFont = fontName;
        }
    }

    // 获取当前模块的字体分辨率
    private int getCurrentModuleFontResolution() {
        if (isBiomeModule) {
            return ModConfig.biomeDisplayConfig.fontResolution;
        } else if (!selectedDimensionId.isEmpty()) {
            for (var custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config.fontResolution;
                }
            }
        }
        return ModConfig.dimensionDisplayConfig.fontResolution;
    }

    // 设置当前模块的字体分辨率
    private void setCurrentModuleFontResolution(int resolution) {
        // 同步更新全局字体配置
        ModConfig.fontConfig.fontResolution = resolution;
        
        if (isBiomeModule) {
            ModConfig.biomeDisplayConfig.fontResolution = resolution;
        } else if (!selectedDimensionId.isEmpty()) {
            for (var custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.fontResolution = resolution;
                    return;
                }
            }
        } else {
            ModConfig.dimensionDisplayConfig.fontResolution = resolution;
        }
    }

    // ========== 渲染方法（同时显示三个模块的预览） ==========
    @Override
    public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        // ========== 问题3：字体实时监测（界面没隐藏时每隔1秒检查一次） ==========
        if (!isInterfaceHidden) {
            long currentTime = System.currentTimeMillis();
            if (currentTime - lastFontCheckTime >= FONT_CHECK_INTERVAL) {
                lastFontCheckTime = currentTime;
                checkFontFolderChanges();
            }
        }

        // 先渲染预览HUD（在最底层）
        if (isPreviewHudVisible && !HudRenderer.isPreviewingAnimation) {
            renderAllModulePreviews(context);
        }

        // 预览动画
        if (HudRenderer.isPreviewingAnimation) {
            HudRenderer.renderPreviewAnimationOnly(context);
        }

        // 强制刷新顶点消费者，确保HUD预览先被提交到GPU
        context.flush();

        // 再渲染界面控件（在顶层，确保能覆盖HUD预览）
        if (!isInterfaceHidden) {
            super.render(context, mouseX, mouseY, delta);
            
            // 在所有控件渲染完成后渲染下拉列表（防止被其他控件遮挡）
            if (fontDropdown != null) {
                fontDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
            if (presetDropdown != null) {
                presetDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
            if (moduleDropdown != null) {
                moduleDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
            }
        } else {
            // 隐藏界面时，手动渲染两个按钮
            hideBtn.render(context, mouseX, mouseY, delta);
            previewBtn.render(context, mouseX, mouseY, delta);
        }

        checkHelpTooltip(mouseX, mouseY);
        if (showTooltip && !tooltipText.isEmpty()) {
            renderTooltip(context, tooltipText, tooltipX, tooltipY);
        }
    }

    private boolean showTooltip = false;
    private String tooltipText = "";
    private int tooltipX = 0;
    private int tooltipY = 0;

    private boolean isTopHelpBtn = false;
    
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
                        tooltipText = getBiomeHelpText();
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

    private String getBiomeHelpText() {
        return Component.translatable("better-biome-display.help.biome").getString();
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

    // ========== 问题3：检查字体文件夹变化 ==========
    private void checkFontFolderChanges() {
        try {
            Minecraft mc = Minecraft.getInstance();
            File fontFolder = new File(mc.gameDirectory, "config/better-biome-display/fonts/");
            if (!fontFolder.exists()) {
                fontFolder.mkdirs();
            }

            // 保存当前选中的字体
            String currentSelectedFont = ModConfig.fontConfig.selectedFont;

            // 重新扫描字体文件夹
            ModConfig.scanFontFolder(fontFolder.getAbsolutePath());

            // 对比字体列表是否变化
            boolean changed = false;
            if (ModConfig.availableFonts.size() != lastFontList.size()) {
                changed = true;
            } else {
                for (int i = 0; i < ModConfig.availableFonts.size(); i++) {
                    if (!ModConfig.availableFonts.get(i).equals(lastFontList.get(i))) {
                        changed = true;
                        break;
                    }
                }
            }

            if (changed) {
                // 更新字体列表快照
                lastFontList = new ArrayList<>(ModConfig.availableFonts);

                // 如果当前选中的字体被删了，回退到默认
                if (!ModConfig.availableFonts.contains(currentSelectedFont)) {
                    ModConfig.fontConfig.selectedFont = "默认";
                    HudRenderer.reloadCustomFont();
                }

                // 重新初始化界面，更新下拉框
                Minecraft.getInstance().setScreen(this);
                isPreviewHudVisible = true;
            }
        } catch (Exception e) {
            System.err.println("[BBD] 检查字体文件夹变化时发生异常：" + e.getMessage());
        }
    }
    // ========== 渲染所有模块的预览（背景→维度→群系） ==========
    private void renderAllModulePreviews(GuiGraphics context) {
        int screenCenterX = this.width / 2;
        int screenCenterY = this.height / 2;

        renderBackgroundPreview(context, screenCenterX, screenCenterY,
                ModConfig.backgroundDisplayConfig.defaultDimensionBackground, true);
        ModConfig.IDisplayConfig dimConfig = getCurrentDimensionDisplayConfig();
        renderModulePreview(context, screenCenterX, screenCenterY,
                dimConfig,
                fixedDimensionName,
                dimConfig.getSelectedFont(),
                dimConfig.getFontResolution());
        renderBackgroundPreview(context, screenCenterX, screenCenterY,
                ModConfig.backgroundDisplayConfig.biomeBackground, false);
        ModConfig.IDisplayConfig biomeConfig = ModConfig.biomeDisplayConfig;
        renderModulePreview(context, screenCenterX, screenCenterY,
                biomeConfig,
                fixedBiomeName,
                biomeConfig.getSelectedFont(),
                biomeConfig.getFontResolution());
    }
    
    private ModConfig.IDisplayConfig getCurrentDimensionDisplayConfig() {
        if (!selectedDimensionId.isEmpty()) {
            for (var custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    return custom.config;
                }
            }
        }
        return ModConfig.dimensionDisplayConfig;
    }

    // 通用模块预览渲染
    private void renderModulePreview(GuiGraphics context, int screenCenterX, int screenCenterY,
                                     Object configObj, Component displayText,
                                     String selectedFont, int fontResolution) {
        int baseX, baseY, fontSize;
        boolean shadowEnabled, softShadowEnabled;
        int shadowX, shadowY;
        ModConfig.Stage stage;
        ModConfig.TextAlign textAlign;
        int outlineWidth;
        ModConfig.Stage fadeInStage, stayStage, fadeOutStage;
        int fadeInMs, stayMs, fadeOutMs;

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
        }

        // 非预览模式：使用当前选中阶段的静态效果
        if (!HudRenderer.isPreviewingAnimation) {
            stage = getStageFromConfig(configObj);
            renderPreviewStage(context, screenCenterX, screenCenterY, baseX, baseY, fontSize,
                    shadowEnabled, softShadowEnabled, shadowX, shadowY, stage, textAlign,
                    outlineWidth, displayText, selectedFont, fontResolution);
            return;
        }

        // 预览模式：基于时间的动态插值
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
                drawPreviewText(context, displayText, drawLeft, drawTop, softShadowColor, 0, fontSizeScale, selectedFont, fontResolution);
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
            drawPreviewText(context, displayText, drawLeft, drawTop, shadowColor, 0, fontSizeScale, selectedFont, fontResolution);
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

    // 从配置获取当前全局阶段对应的Stage对象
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
        } else if (configObj instanceof ModConfig.BiomeBackgroundConfig) {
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

                    RenderSystem.setShaderColor(redF, greenF, blueF, alphaF);
                    // texW/texH 必须是纹理实际尺寸（imageWidth/imageHeight）
                    context.blit(textureId, bx1, by1, 0.0f, 0.0f, bx2 - bx1, by2 - by1, imageWidth, imageHeight);
                    RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

                    context.pose().popPose();
                }
            }
        } catch (Exception e) {
            System.err.println("[BBD] 渲染背景预览失败：" + e.getMessage());
        }
    }

    private void drawPreviewText(GuiGraphics context, Component text, float x, float y, int color) {
        drawPreviewText(context, text, x, y, color, 0, 1.0f, "", 0);
    }

    private void drawPreviewText(GuiGraphics context, Component text, float x, float y, int color, int outlineWidth, float fontSizeScale) {
        drawPreviewText(context, text, x, y, color, outlineWidth, fontSizeScale, "", 0);
    }

    private void drawPreviewText(GuiGraphics context, Component text, float x, float y, int color, int outlineWidth, float fontSizeScale, String selectedFont, int fontResolution) {
        String textStr = text.getString();
        Font defaultRenderer = font;
        boolean useCustomFont = !"默认".equals(selectedFont);
        if (useCustomFont) {
            HudRenderer.ensureFontLoaded(selectedFont, fontResolution);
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
            context.drawString(defaultRenderer, text, (int) x, (int) y, 0xFFFFFFFF, false);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    // 获取当前群系名称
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

    // 获取当前维度名称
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
        // 拖动中途关界面 → 必须解冻，否则字体重载会被"永久冻结"
        HudRenderer.freezeFontReload = false;
    }

    @Override
    public void removed() {
        super.removed();
        HudRenderer.isInSettingsScreen = false;
        HudRenderer.stopPreviewAnimation();
        HudRenderer.freezeFontReload = false;
    }

    // ========== 精确滑块组件 ==========
    private abstract static class PreciseSliderWidget extends AbstractSliderButton {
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
            int trackV = (this.isFocused() ? 20 : 0);
            int thumbV = (this.isHovered() || this.isFocused()) ? 60 : 40;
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

        // 左右键精确微调（1单位）
        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == InputConstants.KEY_LEFT) {
                // 向左：减1单位
                double currentVal = getActualValue();
                double newVal = Math.max(minValue, currentVal - 1);
                this.value = (newVal - minValue) / (maxValue - minValue);
                updateMessage();
                applyValue();
                return true;
            } else if (keyCode == InputConstants.KEY_RIGHT) {
                // 向右：加1单位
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

