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
import net.minecraft.client.gui.widget.TextWidget;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix3x2f;
import java.awt.Desktop;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class BackgroundSettingsScreen extends Screen {
    private final List<Element> stageWidgets = new ArrayList<>();
    private final List<Element> allWidgets = new ArrayList<>();
    private boolean isInterfaceHidden = false;
    private boolean isPreviewHudVisible = true;

    private final Map<String, String> dimensionNameToId = new HashMap<>();

    private final ModConfig.BackgroundDisplayConfig config = ModConfig.backgroundDisplayConfig;
    // 领域模式：编辑领域背景参数而非全局背景配置
    private boolean domainMode = false;
    private com.example.darksoulsstylepatch.domain.Domain domain = null;
    private ModConfig.BackgroundDisplayConfig originalConfig;
    private ModConfig.FontConfig originalFontConfig;
    private ModConfig.BiomeDisplayConfig originalBiomeConfig;
    private ModConfig.DimensionDisplayConfig originalDimensionConfig;
    private ModConfig.SoundDisplayConfig originalSoundConfig;

    /** 参数尚未下载时的占位对象（避免 NPE；这里的修改不会写回领域）。 */
    private ModConfig.BiomeBackgroundConfig pendingBg;

    /** 返回当前模式下的背景参数（领域模式返回领域背景快照，否则返回全局群系背景）。 */
    private ModConfig.BiomeBackgroundConfig getBg() {
        if (!domainMode) return config.biomeBackground;
        // 按需加载下领域可能只有摘要（backgroundConfig 为 null）→ 用占位对象兜底，避免 NPE
        if (domain != null && domain.backgroundConfig != null) return domain.backgroundConfig;
        if (pendingBg == null) pendingBg = new ModConfig.BiomeBackgroundConfig();
        return pendingBg;
    }

    private static final int WIDGET_WIDTH = 68;
    private static final int WIDGET_HEIGHT = 14;
    private static final int SMALL_BTN_WIDTH = 40;
    private static final int SPACING = 2;
    private static final int DROPDOWN_WIDTH = 74;
    private static final int SECTION_SPACING = 15;

    private int screenCenterX;
    private int screenCenterY;

    private ButtonWidget hideBtn;
    private ButtonWidget previewBtn;
    private ButtonWidget addDimensionBtn;
    private ButtonWidget deleteDimensionBtn;

    private ButtonWidget moduleHelpBtn;
    private ButtonWidget presetHelpBtn;
    private ButtonWidget helpBtn;

    private ScrollableDropdownWidget moduleDropdown;
    private ScrollableDropdownWidget imageDropdown;
    private ScrollableDropdownWidget presetDropdown;
    private ScrollableDropdownWidget domainDropdown;
    /** 背景下拉中"资源库分组"的项数（上组标★用；随清单刷新而更新）。 */
    private int libraryImageCount = 0;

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

    private CyclingButtonWidget<Boolean> cooldownToggle;
    private PreciseSliderWidget cooldownSlider;

    // 顶部模块按钮引用（用于状态判断，避免依赖按钮文字）
    private ButtonWidget moduleFontBtn;
    private ButtonWidget moduleBackgroundBtn;
    private ButtonWidget moduleSoundBtn;

    // 阶段切换按钮引用
    private ButtonWidget stageFadeInBtn;
    private ButtonWidget stageStayBtn;
    private ButtonWidget stageFadeOutBtn;

    private Text fixedBiomeName = Text.translatable("better-biome-display.unknown_biome");
    private Text fixedDimensionName = Text.translatable("better-biome-display.unknown_dimension");

    private static final Matrix3x2f tempMatrix = new Matrix3x2f();
    private static final Matrix3x2f shadowMatrix = new Matrix3x2f();
    private static final Matrix3x2f softShadowMatrix = new Matrix3x2f();

    private boolean isBiomeModule = true;
    private String selectedDimensionId = "";

    /** 打开界面时领域背景参数的 JSON 快照："没改动就不保存"，避免把别人领域的背景整体覆盖。 */
    private String originalDomainBgJson;

    private String tooltipText = "";
    private int tooltipX = 0;
    private int tooltipY = 0;
    private boolean showTooltip = false;
    private boolean isTopHelpBtn = false;

    public BackgroundSettingsScreen() {
        this(null, false);
    }

    /** 领域模式构造器：编辑领域背景参数而非全局背景配置。
     *  进入时默认开启"参数切换表"中第一个领域（自己创建 → 被授权 → 无权限的排序）。 */
    public BackgroundSettingsScreen(com.example.darksoulsstylepatch.domain.Domain domain) {
        this(domain, false);
    }

    /** 领域模式构造器。keepSelectedDomain=true：保留传入的领域，不自动跳到第一个（仅顶部模块切换用）。 */
    public BackgroundSettingsScreen(com.example.darksoulsstylepatch.domain.Domain domain, boolean keepSelectedDomain) {
        super(Text.translatable("better-biome-display.title.background"));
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
        // 领域模式：记下背景参数快照（JSON 字符串），关闭时对比"有没有改动"
        if (this.domainMode && this.domain != null && this.domain.backgroundConfig != null) {
            try {
                this.originalDomainBgJson = new com.google.gson.Gson().toJson(this.domain.backgroundConfig);
            } catch (Exception ignored) {
            }
        }
        this.originalConfig = ModConfig.copyBackgroundConfig(config);
        this.originalFontConfig = copyFontConfig(ModConfig.fontConfig);
        this.originalBiomeConfig = ModConfig.copyBiomeConfig(ModConfig.biomeDisplayConfig);
        this.originalDimensionConfig = ModConfig.copyDimensionConfig(ModConfig.dimensionDisplayConfig);
        this.originalSoundConfig = ModConfig.copySoundConfig(ModConfig.soundDisplayConfig);
        ModConfig.currentGlobalStage = ModConfig.StageEditor.STAY;
        ModConfig.currentGlobalModule = ModConfig.ModuleEditor.BACKGROUND;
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
        stageWidgets.clear();

        addModuleButtons(20, 10);
        addControlButtons(this.width - 100, 10);
        if (!domainMode) {
            // 全局模式：群系/维度背景切换表
            addModuleSelector(20, 40);
        } else {
            // 领域模式：用下拉框切换要编辑的领域
            addDomainSelector(20, 40);
        }
        addBaseSettings(this.width/2 - 80, 40);
        int timeSettingsY = 40 + (WIDGET_HEIGHT + SPACING)*2 + 8;
        addTimeSettings(this.width/2 - 80, timeSettingsY);
        int stageSettingsY = timeSettingsY + (WIDGET_HEIGHT + SPACING)*2 + 8;
        addStageDetailSettings(this.width/2 - 80, stageSettingsY);
        addPresetControls(this.width - 160, 40);
        int imageSettingsY = 40 + textRenderer.fontHeight + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SECTION_SPACING;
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
            if (child instanceof net.minecraft.client.gui.widget.ClickableWidget) {
                ClickableWidget clickable = (ClickableWidget) child;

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
        moduleFontBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.biome"), b -> switchGlobalModule(ModConfig.ModuleEditor.BIOME))
                .dimensions(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(moduleFontBtn);
        allWidgets.add(moduleFontBtn);

        moduleBackgroundBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.background"), b -> switchGlobalModule(ModConfig.ModuleEditor.BACKGROUND))
                .dimensions(startX + WIDGET_WIDTH + SPACING, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(moduleBackgroundBtn);
        allWidgets.add(moduleBackgroundBtn);

        moduleSoundBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.sound"), b -> switchGlobalModule(ModConfig.ModuleEditor.SOUND))
                .dimensions(startX + (WIDGET_WIDTH + SPACING)*2, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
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
            updateStageButtonsActive();
            // 修复：显示界面时根据当前维度是否独立配置，恢复正确的按钮启用状态
            updateWidgetActivation();
            // 修复：恢复"添加/删除"按钮的正确启用状态（隐藏再显示后与隐藏前一致）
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

        updateDimensionButtonStates();
    }

    private void updateDimensionButtonStates() {
        // 领域模式下不创建维度按钮（addDimensionBtn/deleteDimensionBtn 为 null）→ 必须先判空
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
            return Text.translatable("better-biome-display.option.biome").getString();
        }
        if ("总维度".equals(dimensionId)) {
            return Text.translatable("better-biome-display.option.overall_dimension").getString();
        }

        // 优先实时翻译，确保不受预设覆盖的 dimensionIdToName 缓存影响，跟随游戏语言显示
        try {
            Identifier dimId = Identifier.of(dimensionId);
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
                Text.literal("X轴位置: " + getCurrentConfig().getBaseX()),
                (getCurrentConfig().getBaseX() + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setBaseX(MathHelper.clamp((int) (this.value * 1000) - 500, -500, 500));
                this.setMessage(Text.literal("X轴位置: " + getCurrentConfig().getBaseX()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(xSlider);
        allWidgets.add(xSlider);

        var ySlider = new PreciseSliderWidget(startX, y + WIDGET_HEIGHT + SPACING, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.literal("Y轴位置: " + getCurrentConfig().getBaseY()),
                (getCurrentConfig().getBaseY() + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setBaseY(MathHelper.clamp((int) (this.value * 1000) - 500, -500, 500));
                this.setMessage(Text.literal("Y轴位置: " + getCurrentConfig().getBaseY()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(ySlider);
        allWidgets.add(ySlider);
    }

    private void addTimeSettings(int startX, int y) {
        var delaySlider = new PreciseSliderWidget(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.display_delay", getCurrentConfig().getDisplayDelay() / 10.0),
                getCurrentConfig().getDisplayDelay() / 50.0, 0, 50) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setDisplayDelay(MathHelper.clamp((int) (this.value * 50), 0, 50));
                this.setMessage(Text.translatable("better-biome-display.display_delay", getCurrentConfig().getDisplayDelay() / 10.0));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(delaySlider);
        allWidgets.add(delaySlider);

        int toggleSize = WIDGET_HEIGHT;
        cooldownToggle = CyclingButtonWidget.onOffBuilder(getCurrentConfig().isCooldownEnabled())
                .build(startX, y + WIDGET_HEIGHT + SPACING, toggleSize, toggleSize, Text.literal(""), (btn, value) -> {
                    getCurrentConfig().setCooldownEnabled(value);
                    btn.setMessage(Text.translatable(value ? "better-biome-display.on" : "better-biome-display.off"));
                    isPreviewHudVisible = true;
                });
        cooldownToggle.setMessage(Text.translatable(getCurrentConfig().isCooldownEnabled() ? "better-biome-display.on" : "better-biome-display.off"));
        cooldownToggle.active = isBiomeModule;
        addDrawableChild(cooldownToggle);
        allWidgets.add(cooldownToggle);

        int sliderWidth = WIDGET_WIDTH - toggleSize - SPACING;
        this.cooldownSlider = new PreciseSliderWidget(startX + toggleSize + SPACING, y + WIDGET_HEIGHT + SPACING, sliderWidth, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.display_cooldown", getCurrentConfig().getCooldown() / 10.0),
                getCurrentConfig().getCooldown() / 6000.0, 0, 6000) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setCooldown(MathHelper.clamp((int) (this.value * 6000), 0, 6000));
                this.setMessage(Text.translatable("better-biome-display.display_cooldown", getCurrentConfig().getCooldown() / 10.0));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        this.cooldownSlider.active = isBiomeModule;
        addDrawableChild(this.cooldownSlider);
        allWidgets.add(this.cooldownSlider);
    }

    private void addStageDetailSettings(int startX, int y) {
        int curY = y;

        stageFadeInBtn = ButtonWidget.builder(Text.translatable("better-biome-display.stage.fadein"), b -> switchStage(ModConfig.StageEditor.FADEIN))
                .dimensions(startX, curY, WIDGET_WIDTH/3 - 1, WIDGET_HEIGHT).build();
        addDrawableChild(stageFadeInBtn);
        stageWidgets.add(stageFadeInBtn);
        allWidgets.add(stageFadeInBtn);

        stageStayBtn = ButtonWidget.builder(Text.translatable("better-biome-display.stage.stay"), b -> switchStage(ModConfig.StageEditor.STAY))
                .dimensions(startX + WIDGET_WIDTH/3 + 1, curY, WIDGET_WIDTH/3 - 1, WIDGET_HEIGHT).build();
        addDrawableChild(stageStayBtn);
        stageWidgets.add(stageStayBtn);
        allWidgets.add(stageStayBtn);

        stageFadeOutBtn = ButtonWidget.builder(Text.translatable("better-biome-display.stage.fadeout"), b -> switchStage(ModConfig.StageEditor.FADEOUT))
                .dimensions(startX + (WIDGET_WIDTH/3)*2 + 2, curY, WIDGET_WIDTH/3 - 1, WIDGET_HEIGHT).build();
        addDrawableChild(stageFadeOutBtn);
        stageWidgets.add(stageFadeOutBtn);
        allWidgets.add(stageFadeOutBtn);

        updateStageButtonsActive();

        curY += WIDGET_HEIGHT + SPACING;

        var opacitySlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.opacity", getCurrentStage().opacity),
                getCurrentStage().opacity / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                getCurrentStage().opacity = MathHelper.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Text.translatable("better-biome-display.opacity", getCurrentStage().opacity));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(opacitySlider);
        stageWidgets.add(opacitySlider);
        curY += WIDGET_HEIGHT + SPACING;

        var timeSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.duration", getCurrentStage().time / 10.0),
                getCurrentStage().time / 600.0, 0, 600) {
            @Override
            protected void updateMessage() {
                getCurrentStage().time = MathHelper.clamp((int) (this.value * 600), 0, 600);
                this.setMessage(Text.translatable("better-biome-display.stage.duration", getCurrentStage().time / 10.0));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(timeSlider);
        stageWidgets.add(timeSlider);
        curY += WIDGET_HEIGHT + SPACING;

        var stageXSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.offset_x", getCurrentStage().x),
                (getCurrentStage().x + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentStage().x = MathHelper.clamp((int) (this.value * 1000) - 500, -500, 500);
                this.setMessage(Text.translatable("better-biome-display.stage.offset_x", getCurrentStage().x));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(stageXSlider);
        stageWidgets.add(stageXSlider);
        curY += WIDGET_HEIGHT + SPACING;

        var stageYSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.offset_y", getCurrentStage().y),
                (getCurrentStage().y + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentStage().y = MathHelper.clamp((int) (this.value * 1000) - 500, -500, 500);
                this.setMessage(Text.translatable("better-biome-display.stage.offset_y", getCurrentStage().y));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(stageYSlider);
        stageWidgets.add(stageYSlider);
        curY += WIDGET_HEIGHT + SPACING;

        var stageScaleXSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.scale_x", getCurrentStage().scaleX),
                getCurrentStage().scaleX / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                getCurrentStage().scaleX = MathHelper.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Text.translatable("better-biome-display.stage.scale_x", getCurrentStage().scaleX));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(stageScaleXSlider);
        stageWidgets.add(stageScaleXSlider);
        curY += WIDGET_HEIGHT + SPACING;

        var stageScaleYSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.scale_y", getCurrentStage().scaleY),
                getCurrentStage().scaleY / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                getCurrentStage().scaleY = MathHelper.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Text.translatable("better-biome-display.stage.scale_y", getCurrentStage().scaleY));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(stageScaleYSlider);
        stageWidgets.add(stageScaleYSlider);
    }

    private void switchStage(ModConfig.StageEditor newStage) {
        ModConfig.currentGlobalStage = newStage;
        client.setScreen(this);
        isPreviewHudVisible = true;
    }

    private void updateStageButtonsActive() {
        boolean shouldDisable = !isBiomeModule && !selectedDimensionId.isEmpty() && !hasCustomDimensionConfig(selectedDimensionId);
        
        for (Element e : stageWidgets) {
            if (e instanceof ClickableWidget clickable) {
                if (shouldDisable) {
                    clickable.active = false;
                    continue;
                }
                
                if (e instanceof ButtonWidget btn) {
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
        TextWidget presetLabel = new TextWidget(Text.translatable("better-biome-display.preset"), textRenderer);
        presetLabel.setPosition(startX, y);
        addDrawableChild(presetLabel);
        allWidgets.add(presetLabel);

        ButtonWidget openFolderBtn = ButtonWidget.builder(Text.translatable("better-biome-display.open_folder"), b -> {
            try {
                // 打开"当前生效的预设目录"（限制模式下为 presets_restrict），避免看到对方预设
                FolderOpener.openFolder(ModConfig.getPresetsDir());
            } catch (Exception e) {
                System.err.println("[BBD] 打开预设文件夹失败：" + e.getMessage());
            }
        }).dimensions(startX + DROPDOWN_WIDTH + SPACING, y, SMALL_BTN_WIDTH + 20, WIDGET_HEIGHT).build();
        addDrawableChild(openFolderBtn);
        allWidgets.add(openFolderBtn);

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
    }

    // 完全照搬维度模块的addFontSettings，只把"字体"改成"图片"，"默认"改成"空"
    private void addImageSettings(int startX, int y) {
        TextWidget imageLabel = new TextWidget(Text.translatable("better-biome-display.image"), textRenderer);
        imageLabel.setPosition(startX, y);
        addDrawableChild(imageLabel);
        allWidgets.add(imageLabel);

        List<String> images = getAvailableImages();
        String currentImage = getCurrentConfig().getSelectedImage();
        // 引用值不在当前列表里（例如限制模式下别人领域引用的非库图片、或本地没有该文件）→ **照样显示它**，
        // 不能退回"空"（那会让人误以为这个领域没设置图片）
        if (currentImage == null || currentImage.isEmpty()) currentImage = "空";

        imageDropdown = new ScrollableDropdownWidget(
                startX, y + textRenderer.fontHeight + SPACING,
                DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Text.literal(currentImage),
                images,
                selectedImage -> {
                    getCurrentConfig().setSelectedImage(selectedImage);
                    imageDropdown.setMessage(Text.literal(selectedImage));
                    isPreviewHudVisible = true;
                }
        );
        // 记录"用户点的是资源库分组还是本地分组"（仅记录来源，不改动下拉显示/列表/去重）
        imageDropdown.setIndexedSelectCallback((idx, name) -> {
            // 双重判定：既看分组下标，也核对"名字确实在资源库清单里"（避免计数与列表不同步时把库文件误记成本地来源）
            boolean fromLibrary = idx < libraryImageCount
                    && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isLibraryName(
                            com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND.name(), name);
            getCurrentConfig().setSelectedImageFromLibrary(fromLibrary);
            if ("空".equals(name)) {
                return;
            }
            if (!domainMode) LocalLimitNotice.warnImage(name);
            if (fromLibrary) {
                // 资源库图片：确保已下载到本地缓存（限制模式下由服务端 server_lib 下发）
                com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureLibraryResource(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND, name);
            }
            // 已按用户要求去掉"限制模式下选了非库文件"的提示词
        });
        imageDropdown.setStarByIndex(idx -> idx < libraryImageCount);
        // 选择框标志以"实际记录的来源"为准：同名本地图片不能被误标成★
        imageDropdown.setClosedMarkerSupplier(() -> domainMode
                ? (domain != null && domain.backgroundConfig != null
                        && Boolean.TRUE.equals(domain.backgroundConfig.selectedImageFromLibrary) ? "★" : "")
                : null);
        imageDropdown.setRefreshOptionsCallback(() -> getAvailableImages());
        com.example.darksoulsstylepatch.domain.client.DomainResourceManager.refreshLibraryList(
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND.name());
        addDrawableChild(imageDropdown);
        allWidgets.add(imageDropdown);

        ButtonWidget openFolderBtn = ButtonWidget.builder(Text.translatable("better-biome-display.open_folder"), b -> {
            try {
                MinecraftClient mc = MinecraftClient.getInstance();
                File imageFolder = new File(mc.runDirectory, "config/better-biome-display/backgrounds/");
                FolderOpener.openFolder(imageFolder);
            } catch (Exception e) {
                System.err.println("[BBD] 打开图片文件夹失败：" + e.getMessage());
            }
        }).dimensions(startX + DROPDOWN_WIDTH + SPACING, y + textRenderer.fontHeight + SPACING,
                SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(openFolderBtn);
        allWidgets.add(openFolderBtn);
    }

    /**
     * 可用背景图片：**资源库图片（★，在上）** + 本地图片（"空" + 本地 png，在下）。
     * 同时更新 libraryImageCount（供 setStarByIndex 只给上组标★）。
     */
    private List<String> getAvailableImages() {
        List<String> images = new ArrayList<>();
        // 资源库图片（服务器清单，在上）——**只在"限制模式 + 领域模式"下列出**：
        // 自由模式只列玩家自己的图片；**全局设置界面（非领域）绝不列资源库**（领域不掺全局）。
        List<String> lib = (domainMode
                && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isServerRestrictMode())
                ? com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getLibraryNames(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.BACKGROUND.name())
                : java.util.Collections.emptyList();
        images.addAll(lib);
        libraryImageCount = lib.size();
        // 本地图片（在下）
        images.add("空");

        try {
            File imageFolder = new File(MinecraftClient.getInstance().runDirectory, "config/better-biome-display/backgrounds/");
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
        ButtonWidget cancelBtn = ButtonWidget.builder(Text.translatable("better-biome-display.button.cancel"), b -> {
            if (domainMode) {
                // 领域模式取消：还原领域三套参数（字体/背景/音效）到本次设置会话开始时的快照，不保存
                if (domain != null) {
                    SettingsEditSession.restoreDomain(domain);
                    HudRenderer.reloadCustomFont();
                    HudRenderer.markConfigDirty();
                }
                SettingsEditSession.end();
                close();
                return;
            }
            // 全局模式取消：还原三模块全部全局配置到会话快照
            SettingsEditSession.restoreGlobal();
            ModConfig.syncToGlobal();
            SettingsEditSession.end();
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
            if (domain.backgroundConfig == null) {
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

    private void addHelpButton(int startX, int y) {
        this.helpBtn = ButtonWidget.builder(Text.literal("?"), b -> {}).dimensions(startX, y, 16, WIDGET_HEIGHT).build();
        addDrawableChild(this.helpBtn);
        allWidgets.add(this.helpBtn);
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
        return Text.translatable(domainMode ? "better-biome-display.help.domain.module" : "better-biome-display.help.module").getString();
    }

    private String getPresetHelpText() {
        return Text.translatable(domainMode ? "better-biome-display.help.domain.preset" : "better-biome-display.help.preset").getString();
    }

    private String getBackgroundHelpText() {
        return Text.translatable(domainMode ? "better-biome-display.help.domain.background" : "better-biome-display.help.background").getString();
    }

    private void refreshAllWidgets() {
        List<Element> childrenCopy = new ArrayList<>(children());
        for (Element child : childrenCopy) {
            remove(child);
        }
        allWidgets.clear();
        stageWidgets.clear();
        init();
    }

    private ModConfig.IBackgroundConfig getCurrentConfig() {
        if (isBiomeModule) {
            return getBg();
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
                    // 字体配置是 BiomeDisplayConfig（不是背景配置），必须用文本专用的阶段取值；
                    // 用 getStageFromConfig 会拿不到而回退成默认 Stage（不透明度 100），导致背景页预览字体不跟随字体页改动
                    ModConfig.Stage stage = getTextStageFromConfig(domain.textConfig);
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
                                domain.textConfig, Text.literal(domainName));
                    }
                }
            }
            return;
        }

        ModConfig.DimensionBackgroundConfig dimBgConfig = getDimensionBackgroundConfig(selectedDimensionId);
        renderBackgroundPreview(context, screenCenterX, screenCenterY,
                dimBgConfig, true);
        renderModulePreview(context, screenCenterX, screenCenterY,
                getCurrentDimensionDisplayConfig(), fixedDimensionName);
        renderBackgroundPreview(context, screenCenterX, screenCenterY,
                getBg(), false);
        renderModulePreview(context, screenCenterX, screenCenterY,
                ModConfig.biomeDisplayConfig, fixedBiomeName);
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
            stage = getStageFromConfig(config);
        } else {
            ModConfig.DimensionBackgroundConfig config = (ModConfig.DimensionBackgroundConfig) backgroundConfig;
            baseX = config.baseX;
            baseY = config.baseY;
            selectedImage = config.selectedImage;
            fromLibrary = config.selectedImageFromLibrary;
            stage = getStageFromConfig(config);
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

    private void renderModulePreview(DrawContext context, int screenCenterX, int screenCenterY,
                                     Object configObj, Text displayText) {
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
            textWidth = textRenderer.getWidth(displayText);
            fontHeight = textRenderer.fontHeight;
        }

        float drawLeft = renderX - textWidth / 2.0f;
        float drawTop = renderY;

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
                float softShadowOffsetX = (float)(shadowX + 1) / fontSizeScale / 2.0f;
                float softShadowOffsetY = (float)(shadowY + 1) / fontSizeScale / 2.0f;
                context.getMatrices().translate(softShadowOffsetX, softShadowOffsetY);
                drawPreviewText(context, displayText, drawLeft, drawTop, softShadowColor, outlineWidth, selectedFont, fontResolution);
                context.getMatrices().set(softShadowMatrix);
            }

            int shadowAlphaInt = Math.max(0, Math.min(255, (int)(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            shadowMatrix.set(context.getMatrices());
            float shadowOffsetX = (float)shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float)shadowY / fontSizeScale / 2.0f;
            context.getMatrices().translate(shadowOffsetX, shadowOffsetY);
            drawPreviewText(context, displayText, drawLeft, drawTop, shadowColor, outlineWidth, selectedFont, fontResolution);
            context.getMatrices().set(shadowMatrix);
        }

        drawPreviewText(context, displayText, drawLeft, drawTop, textColor, outlineWidth, selectedFont, fontResolution);
        context.getMatrices().set(tempMatrix);
    }

    private void drawPreviewText(DrawContext context, Text text, float x, float y, int color) {
        String textStr = text.getString();
        TextRenderer defaultRenderer = textRenderer;
        if (HudRenderer.hasCustomFont()) {
            float extraScale = 1.0f;
            HudRenderer.drawCustomFontString(context, textStr, x, y, color, extraScale);
        } else {
            context.drawText(defaultRenderer, text, (int) x, (int) y, color, false);
        }
    }
    
    private void drawPreviewText(DrawContext context, Text text, float x, float y, int color, 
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
            context.drawText(textRenderer, text, (int) x, (int) y, color, false);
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

    private Text getCurrentBiomeText() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            return Text.translatable("better-biome-display.unknown_biome");
        }
        BlockPos pos = mc.player.getBlockPos();
        var biomeEntry = mc.world.getBiome(pos);
        var biomeKey = biomeEntry.getKey().orElse(null);
        if (biomeKey == null) {
            return Text.translatable("better-biome-display.unknown_biome");
        }
        Identifier biomeId = biomeKey.getValue();
        return HudRenderer.getBiomeName(biomeId);
    }

    private Text getCurrentDimensionText() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            return Text.translatable("better-biome-display.unknown_dimension");
        }
        var dimensionKey = mc.world.getRegistryKey();
        Identifier dimensionId = dimensionKey.getValue();
        return HudRenderer.getDimensionName(dimensionId);
    }

    @Override
    public void close() {
        // 记住"关闭时停在哪个领域"：本次世界会话内，下次打开管理之书直接回到这个领域
        if (domainMode && domain != null) {
            com.example.darksoulsstylepatch.domain.client.DomainManager.setLastOpenedDomain(domain.id);
        }
        super.close();
        HudRenderer.isInSettingsScreen = false;
        HudRenderer.stopPreviewAnimation();
    }

    @Override
    public void removed() {
        super.removed();
        HudRenderer.isInSettingsScreen = false;
        HudRenderer.stopPreviewAnimation();
    }

    private void switchGlobalModule(ModConfig.ModuleEditor newModule) {
        ModConfig.currentGlobalStage = ModConfig.StageEditor.STAY;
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
        context.fill(tooltipX, tooltipY + 1, tooltipX + 1, tooltipY + totalHeight - 1, borderColor);
        context.fill(tooltipX + totalWidth - 1, tooltipY + 1, tooltipX + totalWidth, tooltipY + totalHeight - 1, borderColor);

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
}