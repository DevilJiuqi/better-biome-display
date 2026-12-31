package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.EventHandler;
import com.example.darksoulsstylepatch.config.ModConfig;
import com.example.darksoulsstylepatch.domain.client.DomainManager;
import com.example.darksoulsstylepatch.config.PresetManager;
import com.example.darksoulsstylepatch.util.FolderOpener;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.CyclingButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.widget.TextWidget;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.client.util.InputUtil;
import org.joml.Matrix3x2f;
import java.awt.Desktop;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class BiomeSettingsScreen extends Screen {
    // 控件列表
    private final List<Element> stageWidgets = new ArrayList<>();
    private final List<Element> allWidgets = new ArrayList<>();
    private TextFieldWidget fontSizeInput;
    private boolean isInterfaceHidden = false;
    private boolean isPreviewHudVisible = true;
    // ========== 字体实时监测 ==========
    private long lastFontCheckTime = 0;
    private List<String> lastFontList = new ArrayList<>();
    /** 字体下拉中"资源库分组"的项数（上组标★用；随清单刷新而更新）。 */
    private int libraryFontCount = 0;
    private static final long FONT_CHECK_INTERVAL = 1000; // 1秒检查一次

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

    // 字体配置实例（领域模式下为领域文字参数快照）
    private ModConfig.BiomeDisplayConfig config;
    // 领域模式：编辑领域文字参数而非全局群系配置
    private boolean domainMode = false;
    /**
     * 领域参数还没下载到（清单只给了摘要）。
     * true 时界面用默认值展示，且**禁止保存** —— 否则会用默认值覆盖服务端真实参数。
     */
    private boolean paramsMissing = false;
    /**
     * 用户**手动**选过字体没有。
     *
     * 本地没有领域引用的字体时，界面/渲染可能会把 selectedFont 回退成别的值；
     * 只要用户没主动选过，关闭时就还原成打开时的字体，避免把服务端的真实值覆盖掉。
     */
    private boolean fontTouched = false;
    /** 上次请求"我的列表"的时间（2 秒节流，防止界面重建导致自激循环）。 */
    private static long lastMyListRequestMs = 0L;
    private com.example.darksoulsstylepatch.domain.Domain domain = null;
    // 保存原始配置（取消时恢复）
    private ModConfig.BiomeDisplayConfig originalConfig;
    // 保存原始字体配置
    private ModConfig.FontConfig originalFontConfig;
    // 保存原始维度配置（取消时恢复）
    private ModConfig.DimensionDisplayConfig originalDimensionConfig;
    // 保存原始背景配置（取消时恢复）
    private ModConfig.BackgroundDisplayConfig originalBackgroundConfig;
    // 保存原始音效配置（取消时恢复）
    private ModConfig.SoundDisplayConfig originalSoundConfig;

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
    private ButtonWidget hideBtn;
    private ButtonWidget previewBtn;

    // 自定义下拉框
    private ScrollableDropdownWidget fontDropdown;
    private ScrollableDropdownWidget presetDropdown;
    private ScrollableDropdownWidget moduleDropdown;
    private ScrollableDropdownWidget domainDropdown; // 领域模式：切换要编辑的领域

    // 冷却开关
    private CyclingButtonWidget<Boolean> cooldownToggle;
    private PreciseSliderWidget cooldownSlider;

    // 参数切换表相关
    private boolean isBiomeModule = true;
    private String selectedDimensionId = "";
    private ButtonWidget addDimensionBtn;
    private ButtonWidget deleteDimensionBtn;

    // 帮助按钮引用
    private ButtonWidget moduleHelpBtn;
    private ButtonWidget presetHelpBtn;
    private ButtonWidget helpBtn;

    // 固定名称（打开界面时的群系名称，不变）
    // 顶部模块按钮引用（用于状态判断，避免依赖按钮文字，国际化后文字比较会失效）
    private ButtonWidget moduleFontBtn;
    private ButtonWidget moduleBackgroundBtn;
    private ButtonWidget moduleSoundBtn;

    // 阶段切换按钮引用
    private ButtonWidget stageFadeInBtn;
    private ButtonWidget stageStayBtn;
    private ButtonWidget stageFadeOutBtn;

    // 对齐方式按钮引用
    private ButtonWidget alignLeftBtn;
    private ButtonWidget alignCenterBtn;
    private ButtonWidget alignRightBtn;

    private Text fixedBiomeName = Text.translatable("better-biome-display.unknown_biome");
    private Text fixedDimensionName = Text.translatable("better-biome-display.unknown_dimension");

    // ========== 帧率优化：缓存矩阵对象 ==========
    private static final Matrix3x2f tempMatrix = new Matrix3x2f();
    private static final Matrix3x2f shadowMatrix = new Matrix3x2f();
    private static final Matrix3x2f softShadowMatrix = new Matrix3x2f();

    public BiomeSettingsScreen() {
        this(null, false);
    }

    /**
     * 领域模式构造器：编辑领域文字参数而非全局群系配置。
     * domain 非 null 时为领域模式，config 指向领域文字参数快照。
     * 进入时默认开启"参数切换表"中第一个领域（自己创建 → 被授权 → 无权限的排序）。
     */
    public BiomeSettingsScreen(com.example.darksoulsstylepatch.domain.Domain domain) {
        this(domain, false);
    }

    /**
     * 领域模式构造器。
     * keepSelectedDomain=true：**保留传入的领域**，不自动跳到"参数切换表"第一个。
     * 只用于顶部模块切换（切模块必须留在同一个领域上）。
     */
    public BiomeSettingsScreen(com.example.darksoulsstylepatch.domain.Domain domain, boolean keepSelectedDomain) {
        super(Text.translatable("better-biome-display.title.biome"));
        this.domainMode = domain != null;
        // 打开领域设置界面时**自动补齐**：没缓存 → 下载 + 缺字体贴图就请服务端现画；有缓存 → 什么都不做
        // （放在默认领域选择之前也行，这里统一在下面 if/else 之后执行一次，见方法末尾）
        // 默认开启参数切换表第一个领域（原设计：每次进入都从第一个开始）；
        // 切模块时（keepSelectedDomain=true）保留当前领域，不跳回第一个。
        if (this.domainMode && !keepSelectedDomain) {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            java.util.UUID playerId = mc.player != null ? mc.player.getUuid() : null;
            java.util.List<com.example.darksoulsstylepatch.domain.Domain> displayList =
                    com.example.darksoulsstylepatch.domain.client.DomainManager.getDisplayList(playerId);
            this.domain = (displayList != null && !displayList.isEmpty()) ? displayList.get(0) : domain;
        } else {
            this.domain = domain;
        }
        // 跨模块共享编辑会话：切模块复用快照，重新打开则新拍；领域模式同时继承"字体是否被手动改过"
        if (this.domainMode && this.domain != null) {
            SettingsEditSession.ensureDomainSession(this.domain);
            this.fontTouched = SettingsEditSession.isDomainSessionFor(this.domain) && SettingsEditSession.isFontTouched();
        } else if (!this.domainMode) {
            SettingsEditSession.ensureGlobalSession();
        }
        // 按需加载下，领域可能只拿到"摘要"（参数还没下载）→ 用默认值兜底，避免 NPE。
        boolean missing = this.domainMode && (this.domain == null || this.domain.textConfig == null);
        this.paramsMissing = missing;
        this.config = this.domainMode
                ? (missing ? new ModConfig.BiomeDisplayConfig() : this.domain.textConfig)
                : ModConfig.biomeDisplayConfig;
        // 参数缺失 → 立刻请求详情（内部有 2 秒节流）
        if (missing && this.domain != null && this.domain.id != null) {
            try {
                com.example.darksoulsstylepatch.domain.client.DomainClientNetwork
                        .requestDomainDetail(this.domain.id);
            } catch (Exception ignored) {
            }
        }
        this.originalConfig = ModConfig.copyBiomeConfig(config);
        this.originalFontConfig = copyFontConfig(ModConfig.fontConfig);
        this.originalDimensionConfig = ModConfig.copyDimensionConfig(ModConfig.dimensionDisplayConfig);
        this.originalBackgroundConfig = ModConfig.copyBackgroundConfig(ModConfig.backgroundDisplayConfig);
        this.originalSoundConfig = ModConfig.copySoundConfig(ModConfig.soundDisplayConfig);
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
    private static ModConfig.FontConfig copyFontConfig(ModConfig.FontConfig src) {
        ModConfig.FontConfig copy = new ModConfig.FontConfig();
        copy.selectedFont = src.selectedFont;
        copy.fontResolution = src.fontResolution;
        return copy;
    }

    public static void onPreviewAnimationEnd() {
        isPreviewAnimationFinished = true;
    }

    // ========== 完全透明背景 ==========
    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // 空实现，全透明
    }

    @Override
    protected void init() {
        // 设置界面/切换模块时保持隐藏标记：旧界面 removed() 会清 false，新界面 init() 必须重新置 true
        HudRenderer.isInSettingsScreen = true;
        super.init();
        screenCenterX = this.width / 2;
        screenCenterY = this.height / 2;

        // 打开设置界面时拉一次"当前维度全部可操作领域"（服务端按身份过滤，跨远近都在）。
        // 节流 2 秒：防止"收到列表 → 重建界面 → 又请求 → 又收到"的自激循环。
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastMyListRequestMs > 2000L) {
            lastMyListRequestMs = nowMs;
            try {
                com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.requestMyList();
            } catch (Exception ignored) {
            }
        }
        allWidgets.clear();
        stageWidgets.clear();

        // 1. 顶部模块按钮
        addModuleButtons(20, 10);

        // 2. 隐藏界面 + 预览动画按钮
        addControlButtons(this.width - 100, 10);

        if (domainMode) {
            // ===== 领域模式：用下拉框切换要编辑的领域，删除/修改按钮在切换表右侧 =====
            addDomainSelector(20, 40);
        } else {
            // 3. 参数切换表（群系/总维度/自定义维度）
            addModuleSelector(20, 40);
        }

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

        // 8. 预设管理（领域模式也用，领域预设只存群系参数、与全局预设双向通用）
        addPresetControls(this.width - 160, 40);

        // 9. 字体设置
        // 字体按钮与背景界面的"自定义图片"按钮垂直对齐（SECTION_SPACING 用 15 与图片界面一致）
        int fontSettingsY = 40 + textRenderer.fontHeight + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + 15;
        addFontSettings(this.width - 160, fontSettingsY);

        // 10. 底部确认/取消按钮
        addBottomButtons(this.width - 150, this.height - 30);
        
        // 11. 帮助按钮
        addHelpButton(this.width - 24, this.height - 50);
        
        updateWidgetActivation();
    }

    /**
     * "我的列表"到达后：如果设置界面正开着、且当前内容是残缺的 → 用新列表重建。
     *
     * 残缺 = 没有选中领域 / 参数缺失 / 选中领域已不在内存。
     * 正常情况不重建，避免每次收到列表都闪一下。
     */
    public static void refreshFromMyList() {
        try {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc == null || !(mc.currentScreen instanceof BiomeSettingsScreen s)) return;
            // 用户没在编辑时，先把界面手里的旧领域对象换成"我的列表"里的最新对象，
            // 否则重建控件后字体下拉读的还是旧对象里的旧参数。
            // 关键：判断"有没有本地未保存改动"以跨模块共享会话为准（不能只看新界面的 fontTouched/快照）。
            if (s.domainMode && s.domain != null && s.domain.id != null
                    && !s.fontTouched && !SettingsEditSession.domainEdited(s.domain)) {
                com.example.darksoulsstylepatch.domain.Domain latest = null;
                for (com.example.darksoulsstylepatch.domain.Domain d
                        : com.example.darksoulsstylepatch.domain.client.DomainManager.getManagedList()) {
                    if (d != null && java.util.Objects.equals(d.id, s.domain.id)) {
                        latest = d;
                        break;
                    }
                }
                if (latest != null) {
                    if (latest.textConfig != null) {
                        s.domain = latest;
                        s.config = latest.textConfig;
                        s.originalConfig = ModConfig.copyBiomeConfig(latest.textConfig);
                        s.paramsMissing = false;
                        SettingsEditSession.updateDomainBaseline(latest);
                    } else if (s.paramsMissing || s.config == null) {
                        // 最新条目只有形状、参数还没到 → 保持缺失状态，走原有详情请求兜底，不拿默认值顶掉
                        s.domain = latest;
                        s.paramsMissing = true;
                        SettingsEditSession.updateDomainBaseline(latest);
                        try {
                            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork
                                    .requestDomainDetail(latest.id);
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            // **无条件重建**：界面数据源就是这份列表，数据到了就必须重画，
            // 否则"附近恰好有一个领域"时会误判成"内容已完整"而不刷新（远处看不到全部领域）。
            s.refreshAllWidgets();
            com.example.darksoulsstylepatch.util.BbdLog.diag(
                    "[BBD-DIAG] 设置界面按我的列表重建");
        } catch (Exception ignored) {
        }
    }

    // ========== 1. 顶部模块按钮 ==========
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
    
    private void updateWidgetActivation() {
        boolean shouldDisable = !isBiomeModule && !selectedDimensionId.isEmpty() && !hasCustomDimensionConfig(selectedDimensionId);
        
        if (!shouldDisable) {
            return;
        }
        
        for (var child : children()) {
            if (child instanceof net.minecraft.client.gui.widget.ClickableWidget) {
                ClickableWidget clickable = (ClickableWidget) child;

                // 永久不禁用的控件：下拉框(切换模块/预设/字体)、添加/删除、三个"?"帮助按钮
                if (child == moduleDropdown || child == addDimensionBtn || child == deleteDimensionBtn ||
                    child == moduleHelpBtn || child == presetHelpBtn || child == helpBtn) {
                    continue;
                }

                String message = clickable.getMessage().getString();
                // 永久不禁用的控件：取消/确认、字体/背景/音效 Tab、隐藏界面/显示界面（按钮文字会随状态切换）、预览动画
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

    // ========== 领域模式：领域切换下拉框 + 删除/修改按钮 ==========
    private void addDomainSelector(int startX, int y) {
        // 显示领域列表（单机含全部领域：自己创建 → 有权限 → 无权限；多人只显示可管理）
        MinecraftClient mc = MinecraftClient.getInstance();
        UUID playerId = mc.player != null ? mc.player.getUuid() : null;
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
                    // 切换领域：丢弃当前未保存编辑，加载新领域参数并重建控件（先清空再重建，避免叠加）
                    domain = d;
                    config = d.textConfig;
                    // 切换目标领域 = 开启该领域的新会话快照（原有语义：丢弃上一个领域的未保存改动）
                    SettingsEditSession.startDomain(d);
                    // 换领域 = 换基准：原快照跟着换，否则"有没有改动"会跟上一个领域比
                    originalConfig = ModConfig.copyBiomeConfig(config);
                    fontTouched = false;
                    // 切到的这个领域也要按需补齐一轮（没缓存就下载 + 缺字体贴图就请求现画）
                    com.example.darksoulsstylepatch.domain.client.DomainResourceManager
                            .requestDomainSettingsEnsureForNewDomain();
                    lastDomainEnsureMs = 0L;
                    previewTexRetryName = null;
                    previewTexRetryCount = 0;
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
                    MinecraftClient delMc = MinecraftClient.getInstance();
                    UUID delPlayerId = delMc.player != null ? delMc.player.getUuid() : null;
                    boolean isLocalSingle = com.example.darksoulsstylepatch.domain.client.DomainManager.isSingleplayerLocal();
                    if (!isLocalSingle && (domain == null || domain.owner == null || delPlayerId == null || !domain.owner.equals(delPlayerId))) {
                        if (delMc.player != null) {
                            delMc.player.sendMessage(Text.translatable("domain.error.delete_owner"), true);
                        }
                        return;
                    }
                    delMc.setScreen(
                            new com.example.darksoulsstylepatch.domain.client.DomainDeleteConfirmScreen(domain, () -> {
                                DomainManager.remove(domain);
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
                            () -> {
                                close();
                                // 消息栏提示玩家：手持法杖编辑该领域选区
                                net.minecraft.client.MinecraftClient.getInstance().player
                                        .sendMessage(Text.translatable("domain.edit.enter", domainName()), true);
                            },
                            lockerName -> net.minecraft.client.MinecraftClient.getInstance().player
                                    .sendMessage(Text.translatable("domain.edit.locked",
                                            lockerName == null || lockerName.isEmpty() ? "?" : lockerName), true));
                })
                .dimensions(btnX, y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(modifyDomainBtn);
        allWidgets.add(modifyDomainBtn);

        // 修改当前所在领域：找到玩家当前所在位置且拥有权限的领域并进入其修改状态
        ButtonWidget modifyHereDomainBtn = ButtonWidget.builder(
                Text.translatable("domain.button.modify_here"),
                b -> {
                    com.example.darksoulsstylepatch.domain.Domain here = findDomainAtPlayer();
                    if (here != null) {
                        com.example.darksoulsstylepatch.domain.client.DomainInputHandler.beginShapeEdit(here,
                                () -> {
                                    close();
                                    net.minecraft.client.MinecraftClient.getInstance().player
                                            .sendMessage(Text.translatable("domain.edit.enter",
                                                    here.name == null ? "" : here.name), true);
                                },
                                lockerName -> net.minecraft.client.MinecraftClient.getInstance().player
                                        .sendMessage(Text.translatable("domain.edit.locked",
                                                lockerName == null || lockerName.isEmpty() ? "?" : lockerName), true));
                    } else {
                        // 未处于任何有权限的领域：消息栏通知
                        net.minecraft.client.MinecraftClient.getInstance().player
                                .sendMessage(Text.translatable("domain.not_in_domain"), true);
                    }
                })
                .dimensions(btnX, y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(modifyHereDomainBtn);
        allWidgets.add(modifyHereDomainBtn);

        // 撤销修改领域：复原进入修改前的形状并取消编辑状态（防止操作失误）
        ButtonWidget undoEditDomainBtn = ButtonWidget.builder(
                Text.translatable("domain.button.undo_edit"),
                b -> {
                    com.example.darksoulsstylepatch.domain.client.DomainSelection sel =
                            com.example.darksoulsstylepatch.domain.client.DomainInputHandler.getSelection();
                    if (sel.isEditingMode()) {
                        java.util.UUID prevEditId = sel.getEditingDomainId();
                        if (sel.undoEditing()) {
                            // 撤销修改并恢复原形状后，释放服务端编辑锁
                            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendEditLockRelease(prevEditId);
                            net.minecraft.client.MinecraftClient.getInstance().player
                                    .sendMessage(Text.translatable("domain.edit.undone"), true);
                        }
                    } else {
                        net.minecraft.client.MinecraftClient.getInstance().player
                                .sendMessage(Text.translatable("domain.edit.not_editing"), true);
                    }
                })
                .dimensions(btnX, y + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING + WIDGET_HEIGHT + SPACING, SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(undoEditDomainBtn);
        allWidgets.add(undoEditDomainBtn);
    }

    /** 当前领域名称（用于提示消息）。 */
    private String domainName() {
        return domain != null && domain.name != null ? domain.name : "";
    }

    /** 查找玩家当前所在位置且拥有权限的领域（遍历客户端领域管理器）。 */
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
        // 领域模式下**不创建**"维度"相关按钮（addDimensionBtn/deleteDimensionBtn 为 null）→ 必须先判空，
        // 否则 setAllWidgetsEnabled 触发时直接 NPE 崩客户端（crash 日志已抓到这一处）。
        if (addDimensionBtn == null && deleteDimensionBtn == null) return;
        if (isBiomeModule || selectedDimensionId.isEmpty()) {
            if (addDimensionBtn != null) addDimensionBtn.active = false;
            if (deleteDimensionBtn != null) deleteDimensionBtn.active = false;
        } else {
            boolean hasCustomDimension = hasCustomDimensionConfig(selectedDimensionId);
            if (addDimensionBtn != null) addDimensionBtn.active = !hasCustomDimension;
            if (deleteDimensionBtn != null) deleteDimensionBtn.active = hasCustomDimension;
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
        if ("群系".equals(dimensionId)) return Text.translatable("better-biome-display.option.biome").getString();
        if ("总维度".equals(dimensionId)) return Text.translatable("better-biome-display.option.overall_dimension").getString();

        // 优先实时翻译，确保不受预设覆盖的 dimensionIdToName 缓存影响，跟随游戏语言显示
        try {
            net.minecraft.util.Identifier dimId = net.minecraft.util.Identifier.of(dimensionId);
            if (dimId != null) {
                return HudRenderer.getDimensionName(dimId).getString();
            }
        } catch (Exception e) {
            // 解析失败时退回缓存
        }

        String mappedName = ModConfig.backgroundDisplayConfig.dimensionIdToName.get(dimensionId);
        if (mappedName != null) {
            return mappedName;
        }
        
        try {
            net.minecraft.util.Identifier id = net.minecraft.util.Identifier.of(dimensionId);
            String translationKey = "dimension." + id.getNamespace() + "." + id.getPath();
            Text translated = Text.translatable(translationKey);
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
        List<Element> childrenCopy = new ArrayList<>(children());
        for (Element child : childrenCopy) {
            remove(child);
        }
        allWidgets.clear();
        stageWidgets.clear();
        init();
    }

    private ModConfig.IDisplayConfig getCurrentConfig() {
        if (domainMode) {
            // 领域模式：始终返回领域文字参数（领域HUD文字配置）
            return config;
        }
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
        ModConfig.currentGlobalModule = newModule;
        // 切模块 = 新界面，但复用同一个设置会话快照（保留未保存改动 / 保证取消能全量回退）
        SettingsEditSession.markModuleSwitch();
        if (domainMode) {
            // 领域模式：三大模块共享同一个领域，跳转时传入领域参数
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

    // 2. 隐藏界面 + 预览动画按钮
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
            validateFontSize();
            isInterfaceHidden = true;
            isPreviewHudVisible = false;
            setAllWidgetsEnabled(false);
            if (domainMode && domain != null) {
                // 领域模式：预览领域 HUD（只显示领域背景 + 领域名）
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
            updateAlignButtonsActive();
            // 修复：显示界面时根据当前维度是否独立配置，恢复正确的按钮启用状态
            updateWidgetActivation();
            // 修复：恢复"添加/删除"按钮的正确启用状态（隐藏再显示后与隐藏前一致）
            updateDimensionButtonStates();
        }
    }

    // 3. 基础设置：X/Y轴
    private void addBaseSettings(int startX, int y) {
        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        PreciseSliderWidget xSlider = new PreciseSliderWidget(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.pos.x", currentConfig.getBaseX()), (currentConfig.getBaseX() + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setBaseX(MathHelper.clamp((int) (this.value * 1000) - 500, -500, 500));
                this.setMessage(Text.translatable("better-biome-display.pos.x", getCurrentConfig().getBaseX()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(xSlider);
        allWidgets.add(xSlider);

        PreciseSliderWidget ySlider = new PreciseSliderWidget(startX, y + WIDGET_HEIGHT + SPACING, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.pos.y", currentConfig.getBaseY()), (currentConfig.getBaseY() + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setBaseY(MathHelper.clamp((int) (this.value * 1000) - 500, -500, 500));
                this.setMessage(Text.translatable("better-biome-display.pos.y", getCurrentConfig().getBaseY()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(ySlider);
        allWidgets.add(ySlider);
    }

    // 4. 时间设置
    private void addTimeSettings(int startX, int y) {
        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        PreciseSliderWidget delaySlider = new PreciseSliderWidget(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.display_delay", currentConfig.getDisplayDelay() / 10.0), currentConfig.getDisplayDelay() / 50.0, 0, 50) {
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
        cooldownToggle = CyclingButtonWidget.onOffBuilder(currentConfig.isCooldownEnabled())
                .build(startX, y + WIDGET_HEIGHT + SPACING, toggleSize, toggleSize, Text.literal(""), (btn, value) -> {
                    getCurrentConfig().setCooldownEnabled(value);
                    btn.setMessage(Text.translatable(value ? "better-biome-display.on" : "better-biome-display.off"));
                    ModConfig.syncToGlobal();
                    isPreviewHudVisible = true;
                });
        cooldownToggle.setMessage(Text.translatable(currentConfig.isCooldownEnabled() ? "better-biome-display.on" : "better-biome-display.off"));
        cooldownToggle.active = isBiomeModule;
        addDrawableChild(cooldownToggle);
        allWidgets.add(cooldownToggle);

        int sliderWidth = WIDGET_WIDTH - toggleSize - SPACING;
        this.cooldownSlider = new PreciseSliderWidget(startX + toggleSize + SPACING, y + WIDGET_HEIGHT + SPACING, sliderWidth, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.display_cooldown", currentConfig.getCooldown() / 10.0), currentConfig.getCooldown() / 6000.0, 0, 6000) {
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

    // 5. 阴影设置
    private void addShadowSettings(int startX, int y) {
        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        TextWidget fontSizeLabel = new TextWidget(Text.translatable("better-biome-display.font_size"), textRenderer);
        fontSizeLabel.setPosition(startX, y);
        addDrawableChild(fontSizeLabel);
        allWidgets.add(fontSizeLabel);

        fontSizeInput = new TextFieldWidget(textRenderer, startX + 60, y, TEXT_FIELD_WIDTH, WIDGET_HEIGHT, Text.translatable("better-biome-display.font_size")) {
            @Override
            public boolean keyPressed(KeyInput keyInput) {
                if (InputUtil.isKeyPressed(client.getWindow(), InputUtil.GLFW_KEY_ENTER)) {
                    validateFontSize();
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
                    validateFontSize();
                    isPreviewHudVisible = true;
                }
            }
            @Override
            public boolean mouseClicked(Click click, boolean bl) {
                return super.mouseClicked(click, bl);
            }
        };
        fontSizeInput.setText(String.valueOf(currentConfig.getFontSize()));
        fontSizeInput.setMaxLength(4);
        fontSizeInput.setChangedListener(text -> {
            String filtered = text.replaceAll("[^0-9]", "");
            if (!filtered.equals(text)) fontSizeInput.setText(filtered);
        });
        addDrawableChild(fontSizeInput);
        allWidgets.add(fontSizeInput);

        CyclingButtonWidget<Boolean> shadowToggle = CyclingButtonWidget.onOffBuilder(currentConfig.isShadowEnabled())
                .build(startX, y + WIDGET_HEIGHT + SPACING, WIDGET_WIDTH, WIDGET_HEIGHT, Text.literal(""), (btn, value) -> {
                    getCurrentConfig().setShadowEnabled(value);
                    btn.setMessage(Text.translatable("better-biome-display.shadow_toggle",
                            value ? Text.translatable("better-biome-display.on") : Text.translatable("better-biome-display.off")));
                    isPreviewHudVisible = true;
                });
        shadowToggle.setMessage(Text.translatable("better-biome-display.shadow_toggle",
                currentConfig.isShadowEnabled() ? Text.translatable("better-biome-display.on") : Text.translatable("better-biome-display.off")));
        addDrawableChild(shadowToggle);
        allWidgets.add(shadowToggle);

        CyclingButtonWidget<Boolean> softShadowToggle = CyclingButtonWidget.onOffBuilder(currentConfig.isSoftShadowEnabled())
                .build(startX, y + (WIDGET_HEIGHT + SPACING)*2, WIDGET_WIDTH, WIDGET_HEIGHT, Text.literal(""), (btn, value) -> {
                    getCurrentConfig().setSoftShadowEnabled(value);
                    btn.setMessage(Text.translatable("better-biome-display.soft_shadow",
                            value ? Text.translatable("better-biome-display.on") : Text.translatable("better-biome-display.off")));
                    isPreviewHudVisible = true;
                });
        softShadowToggle.setMessage(Text.translatable("better-biome-display.soft_shadow",
                currentConfig.isSoftShadowEnabled() ? Text.translatable("better-biome-display.on") : Text.translatable("better-biome-display.off")));
        addDrawableChild(softShadowToggle);
        allWidgets.add(softShadowToggle);

        PreciseSliderWidget shadowXSlider = new PreciseSliderWidget(startX, y + (WIDGET_HEIGHT + SPACING)*3, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.shadow_x", currentConfig.getShadowX()), (currentConfig.getShadowX() + 10) / 20.0, -10, 10) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setShadowX(MathHelper.clamp((int) (this.value * 20) - 10, -10, 10));
                this.setMessage(Text.translatable("better-biome-display.shadow_x", getCurrentConfig().getShadowX()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(shadowXSlider);
        allWidgets.add(shadowXSlider);

        PreciseSliderWidget shadowYSlider = new PreciseSliderWidget(startX, y + (WIDGET_HEIGHT + SPACING)*4, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.shadow_y", currentConfig.getShadowY()), (currentConfig.getShadowY() + 10) / 20.0, -10, 10) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setShadowY(MathHelper.clamp((int) (this.value * 20) - 10, -10, 10));
                this.setMessage(Text.translatable("better-biome-display.shadow_y", getCurrentConfig().getShadowY()));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(shadowYSlider);
        allWidgets.add(shadowYSlider);

        // ========== 字体清晰度（根据当前模块使用不同的字体配置） ==========
        PreciseSliderWidget fontResolutionSlider = new PreciseSliderWidget(startX, y + (WIDGET_HEIGHT + SPACING)*5, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.font_resolution", getCurrentModuleFontResolution()),
                (getCurrentModuleFontResolution() - 1) / 19.0, 1, 20) {
            @Override
            protected void updateMessage() {
                int resolution = MathHelper.clamp((int) (this.value * 19) + 1, 1, 20);
                setCurrentModuleFontResolution(resolution);
                this.setMessage(Text.translatable("better-biome-display.font_resolution", resolution));
                isPreviewHudVisible = true;
                // 防高频：拖动中只记时间，**停稳/松手 1.5 秒**后才真正重载一次字体
                // （400ms 太短：频繁调整清晰度时连续重光栅化会崩 native，实测崩过）
                // 拖动中一律不重载 ✔（保留）；停稳后的等待按场景区分：
                //   领域（要服务端绘制 + 传输 ✗）→ 500ms；全局（纯本地 ✗）→ 200ms
                pendingFontReloadAtMs = System.currentTimeMillis() + (domainMode ? 500L : 200L);
                // 拖动期间**冻结字体重载**（只用当前渲染器画预览；停稳后统一重载一次）
                HudRenderer.freezeFontReload = true;
            }
            @Override
            protected void applyValue() {}
        };
        fontResolutionSliderRef = fontResolutionSlider;
        addDrawableChild(fontResolutionSlider);
        allWidgets.add(fontResolutionSlider);
        // 立即算一次可用状态（资源库字体不该被误判成"无字体库"；本地字体下载完成后由每秒刷新启用）
        refreshFontSliderAvailability();
    }

    // 6. 阶段详细设置
    private void addStageDetailSettings(int startX, int y) {
        // 阶段切换按钮（淡入/显示/淡出）- 小按钮尺寸 40px宽
        stageFadeInBtn = ButtonWidget.builder(Text.translatable("better-biome-display.stage.fadein"), b -> switchStage(ModConfig.StageEditor.FADEIN))
                .dimensions(startX, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(stageFadeInBtn);
        stageWidgets.add(stageFadeInBtn);
        allWidgets.add(stageFadeInBtn);

        stageStayBtn = ButtonWidget.builder(Text.translatable("better-biome-display.stage.stay"), b -> switchStage(ModConfig.StageEditor.STAY))
                .dimensions(startX + SMALL_BTN_WIDTH + SPACING, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(stageStayBtn);
        stageWidgets.add(stageStayBtn);
        allWidgets.add(stageStayBtn);

        stageFadeOutBtn = ButtonWidget.builder(Text.translatable("better-biome-display.stage.fadeout"), b -> switchStage(ModConfig.StageEditor.FADEOUT))
                .dimensions(startX + (SMALL_BTN_WIDTH + SPACING)*2, y, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(stageFadeOutBtn);
        stageWidgets.add(stageFadeOutBtn);
        allWidgets.add(stageFadeOutBtn);

        // 设置当前阶段按钮状态
        updateStageButtonsActive();

        // 阶段参数控件
        ModConfig.Stage currentStage = getCurrentStageConfig();
        int curY = y + WIDGET_HEIGHT + SPACING;

        // 阶段时间
        PreciseSliderWidget timeSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.time", currentStage.time / 10.0),
                currentStage.time / 300.0, 0, 300) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.time = MathHelper.clamp((int) (this.value * 300), 0, 300);
                this.setMessage(Text.translatable("better-biome-display.stage.time", stage.time / 10.0));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(timeSlider);
        allWidgets.add(timeSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 阶段X轴偏移
        PreciseSliderWidget stageXSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.offset_x", currentStage.x),
                (currentStage.x + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.x = MathHelper.clamp((int) (this.value * 1000) - 500, -500, 500);
                this.setMessage(Text.translatable("better-biome-display.stage.offset_x", stage.x));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(stageXSlider);
        allWidgets.add(stageXSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 阶段Y轴偏移
        PreciseSliderWidget stageYSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.offset_y", currentStage.y),
                (currentStage.y + 500) / 1000.0, -500, 500) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.y = MathHelper.clamp((int) (this.value * 1000) - 500, -500, 500);
                this.setMessage(Text.translatable("better-biome-display.stage.offset_y", stage.y));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(stageYSlider);
        allWidgets.add(stageYSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 阶段X轴缩放
        PreciseSliderWidget stageScaleXSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.scale_x", currentStage.scaleX),
                currentStage.scaleX / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.scaleX = MathHelper.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Text.translatable("better-biome-display.stage.scale_x", stage.scaleX));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(stageScaleXSlider);
        allWidgets.add(stageScaleXSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 阶段Y轴缩放
        PreciseSliderWidget stageScaleYSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.stage.scale_y", currentStage.scaleY),
                currentStage.scaleY / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.scaleY = MathHelper.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Text.translatable("better-biome-display.stage.scale_y", stage.scaleY));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(stageScaleYSlider);
        allWidgets.add(stageScaleYSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 颜色R
        PreciseSliderWidget rSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.color.red", currentStage.r),
                currentStage.r / 255.0, 0, 255) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.r = MathHelper.clamp((int) (this.value * 255), 0, 255);
                this.setMessage(Text.translatable("better-biome-display.color.red", stage.r));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(rSlider);
        allWidgets.add(rSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 颜色G
        PreciseSliderWidget gSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.color.green", currentStage.g),
                currentStage.g / 255.0, 0, 255) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.g = MathHelper.clamp((int) (this.value * 255), 0, 255);
                this.setMessage(Text.translatable("better-biome-display.color.green", stage.g));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(gSlider);
        allWidgets.add(gSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 颜色B
        PreciseSliderWidget bSlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.color.blue", currentStage.b),
                currentStage.b / 255.0, 0, 255) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.b = MathHelper.clamp((int) (this.value * 255), 0, 255);
                this.setMessage(Text.translatable("better-biome-display.color.blue", stage.b));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(bSlider);
        allWidgets.add(bSlider);
        curY += WIDGET_HEIGHT + SPACING;

        // 不透明度
        PreciseSliderWidget opacitySlider = new PreciseSliderWidget(startX, curY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.opacity", currentStage.opacity),
                currentStage.opacity / 100.0, 0, 100) {
            @Override
            protected void updateMessage() {
                ModConfig.Stage stage = getCurrentStageConfig();
                stage.opacity = MathHelper.clamp((int) (this.value * 100), 0, 100);
                this.setMessage(Text.translatable("better-biome-display.opacity", stage.opacity));
                isPreviewHudVisible = true;
            }
            @Override
            protected void applyValue() {}
        };
        addDrawableChild(opacitySlider);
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
        client.setScreen(this);
        isPreviewHudVisible = true;
    }

    // 更新阶段按钮激活状态
    private void updateStageButtonsActive() {
        for (Element e : stageWidgets) {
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

    private void addHelpButton(int startX, int y) {
        this.helpBtn = ButtonWidget.builder(Text.literal("?"), b -> {}).dimensions(startX, y, 16, WIDGET_HEIGHT).build();
        addDrawableChild(this.helpBtn);
        allWidgets.add(this.helpBtn);
    }

    // 7. 预设管理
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
                            // 领域模式：只应用群系参数（领域预设/全局预设双向通用）
                            if (ModConfig.loadDomainPreset(selectedPreset, domain)) {
                                config = domain.textConfig;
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
            // 保存预设 = 进入命名界面输入名称（文件名即显示名），领域模式存当前领域整套参数、全局模式存全局配置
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
            // 领域模式：选中全局预设（非领域预设）时提示无法覆盖，防误触（规格十四.4）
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

    // 8. 字体设置（根据当前模块使用不同的字体配置）
    /**
     * 构建字体下拉选项：**资源库字体（★，在上）** + **本地字体（在下）**，两组各自顺序排列
     * （资源库为服务器清单顺序、本地为 ModConfig.availableFonts 顺序，均非混合）。
     * 返回资源库项数量，供 setStarByIndex 只给上组标★（同名文件分处两区也能正确区分）。
     */
    private int rebuildFontDropdownOptions(List<String> out) {
        out.clear();
        // 资源库分组**只在"限制模式 + 领域模式"下列出**：
        //  · 限制模式关闭 → 不列（服主没开限制就别塞库文件）；
        //  · **全局设置界面（非领域模式）→ 不列**（领域的东西不能掺进全局里）。
        List<String> lib = (domainMode
                && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isServerRestrictMode())
                ? com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getLibraryNames(
                        com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT.name())
                : java.util.Collections.emptyList();
        out.addAll(lib);
        out.addAll(ModConfig.availableFonts);
        return lib.size();
    }

    private void addFontSettings(int startX, int y) {
        TextWidget fontLabel = new TextWidget(Text.translatable("better-biome-display.font"), textRenderer);
        fontLabel.setPosition(startX, y);
        addDrawableChild(fontLabel);
        allWidgets.add(fontLabel);

        List<String> fontOptions = new ArrayList<>();
        libraryFontCount = rebuildFontDropdownOptions(fontOptions);
        fontDropdown = new ScrollableDropdownWidget(
                startX, y + textRenderer.fontHeight + SPACING,
                DROPDOWN_WIDTH, WIDGET_HEIGHT,
                Text.literal(getCurrentModuleFont()),
                fontOptions,
                selectedFont -> {
                    fontTouched = true;
                    if (domainMode) SettingsEditSession.markFontTouched();
                    setCurrentModuleFont(selectedFont);
                    fontDropdown.setMessage(Text.literal(selectedFont));
                    isPreviewHudVisible = true;
                    HudRenderer.reloadCustomFont();
                    // 换字体 = 事件驱动刷新一次清晰度/描边的可用状态（资源库字体始终可调）
                    refreshFontSliderAvailability();
                }
        );
        // 记录"用户点的是资源库分组还是本地分组"（仅记录来源，不改动下拉显示/列表/去重）
        fontDropdown.setIndexedSelectCallback((idx, name) -> {
            if (!domainMode) LocalLimitNotice.warnFont(name);
            // 双重判定：既看分组下标，也核对"名字确实在资源库清单里"。
            // 只按下标判定时，一旦清单一到/模式切换导致计数与显示列表短暂不同步，
            // 库文件就会被误记成"本地来源" → 服务端按本地来源取字体取不到 → 掉回默认字体。
            boolean fromLibrary = idx < libraryFontCount
                    && com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isLibraryName(
                            com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT.name(), name);
            setCurrentModuleFontFromLibrary(fromLibrary);
            // 规格四（已定）：**不再下发资源库字体原文件**。
            // 原先这里会 ensureLibraryResource(FONT, …) 把库字体 TTF 下到玩家端缓存，现已删除：
            // 库字体只由服务端生成"领域名+字体"贴图下发；本地没有该 TTF 时，预览/HUD 一律走贴图
            // （贴图还没到位 → 沿用上一次成功的贴图），不再需要本地字体文件。
            // 已按用户要求去掉"限制模式下选了非库文件"的提示词（领域/全局都不再提示）
            // 规格四"用字体就现画"：刚选完字体立刻请服务端画一张（本地没有该字体时，预览/动画就能显示出来）
            requestPreviewFontTexture();
        });
        fontDropdown.setStarByIndex(idx -> idx < libraryFontCount);
        // 选择框标志以"实际记录的来源"为准：同名本地文件不能被误标成★（领域模式读领域快照里的来源标记）
        fontDropdown.setClosedMarkerSupplier(() -> domainMode
                ? (Boolean.TRUE.equals(config.selectedFontFromLibrary) ? "★" : "")
                : null);
        fontDropdown.setRefreshOptionsCallback(() -> {
            ModConfig.scanFontFolder();
            List<String> opts = new ArrayList<>();
            libraryFontCount = rebuildFontDropdownOptions(opts);
            return opts;
        });
        // 打开界面即强制拉取资源库字体清单（仅元数据；忽略 60 秒去重，管理员换文件后重开界面即生效）
        com.example.darksoulsstylepatch.domain.client.DomainResourceManager.refreshLibraryList(
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT.name());
        addDrawableChild(fontDropdown);
        allWidgets.add(fontDropdown);

        // 打开文件夹按钮（在下拉框右边）
        ButtonWidget openFolderBtn = ButtonWidget.builder(Text.translatable("better-biome-display.open_folder"), b -> {
            try {
                MinecraftClient mc = MinecraftClient.getInstance();
                File fontFolder = new File(mc.runDirectory, "config/better-biome-display/fonts/");
                FolderOpener.openFolder(fontFolder);
            } catch (Exception e) {
                System.err.println("[BBD] 打开字体文件夹失败：" + e.getMessage());
            }
        }).dimensions(startX + DROPDOWN_WIDTH + SPACING, y + textRenderer.fontHeight + SPACING,
                SMALL_BTN_WIDTH + 10, WIDGET_HEIGHT).build();
        addDrawableChild(openFolderBtn);
        allWidgets.add(openFolderBtn);

        int alignY = y + textRenderer.fontHeight + SPACING + WIDGET_HEIGHT + SPACING;

        ModConfig.IDisplayConfig currentConfig = getCurrentConfig();
        alignLeftBtn = ButtonWidget.builder(Text.translatable("better-biome-display.align.left"), b -> {
            getCurrentConfig().setTextAlign(ModConfig.TextAlign.LEFT);
            updateAlignButtonsActive();
            isPreviewHudVisible = true;
        }).dimensions(startX, alignY, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(alignLeftBtn);
        allWidgets.add(alignLeftBtn);
        stageWidgets.add(alignLeftBtn);

        alignCenterBtn = ButtonWidget.builder(Text.translatable("better-biome-display.align.center"), b -> {
            getCurrentConfig().setTextAlign(ModConfig.TextAlign.CENTER);
            updateAlignButtonsActive();
            isPreviewHudVisible = true;
        }).dimensions(startX + SMALL_BTN_WIDTH + SPACING, alignY, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(alignCenterBtn);
        allWidgets.add(alignCenterBtn);
        stageWidgets.add(alignCenterBtn);

        alignRightBtn = ButtonWidget.builder(Text.translatable("better-biome-display.align.right"), b -> {
            getCurrentConfig().setTextAlign(ModConfig.TextAlign.RIGHT);
            updateAlignButtonsActive();
            isPreviewHudVisible = true;
        }).dimensions(startX + (SMALL_BTN_WIDTH + SPACING)*2, alignY, SMALL_BTN_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(alignRightBtn);
        allWidgets.add(alignRightBtn);
        stageWidgets.add(alignRightBtn);

        updateAlignButtonsActive();

        int outlineY = alignY + WIDGET_HEIGHT + SPACING;
        PreciseSliderWidget outlineSlider = new PreciseSliderWidget(startX, outlineY, WIDGET_WIDTH, WIDGET_HEIGHT,
                Text.translatable("better-biome-display.outline_width", currentConfig.getOutlineWidth()),
                currentConfig.getOutlineWidth() / 10.0, 0, 10) {
            @Override
            protected void updateMessage() {
                getCurrentConfig().setOutlineWidth(MathHelper.clamp((int) (this.value * 10), 0, 10));
                this.setMessage(Text.translatable("better-biome-display.outline_width", getCurrentConfig().getOutlineWidth()));
                isPreviewHudVisible = true;
                // 同上：描边变化也要重建字体贴图 → 拖动中只记时间，**停稳/松手 1.5 秒**后统一重载一次
                // 拖动中一律不重载 ✔（保留）；停稳后的等待按场景区分：
                //   领域（要服务端绘制 + 传输 ✗）→ 500ms；全局（纯本地 ✗）→ 200ms
                pendingFontReloadAtMs = System.currentTimeMillis() + (domainMode ? 500L : 200L);
                // 拖动期间**冻结字体重载**（只用当前渲染器画预览；停稳后统一重载一次）
                HudRenderer.freezeFontReload = true;
            }
            @Override
            protected void applyValue() {}
        };
        outlineSliderRef = outlineSlider;
        addDrawableChild(outlineSlider);
        allWidgets.add(outlineSlider);
        refreshFontSliderAvailability();

        // 领域模式：不提供 F1 隐藏切换按钮，跟随全局设置（玩家全局设置 F1 隐藏则领域 HUD 一起隐藏）
        if (!domainMode) {
            int f1Y = outlineY + WIDGET_HEIGHT + SPACING;
            CyclingButtonWidget<Boolean> f1Toggle = CyclingButtonWidget.onOffBuilder(ModConfig.hideHudOnF1)
                    .build(startX, f1Y, WIDGET_WIDTH, WIDGET_HEIGHT, Text.literal(""), (btn, value) -> {
                        ModConfig.hideHudOnF1 = value;
                        btn.setMessage(Text.translatable(value ? "better-biome-display.f1_hide" : "better-biome-display.f1_show"));
                        isPreviewHudVisible = true;
                        ModConfig.syncToGlobal();
                    });
            f1Toggle.setMessage(Text.translatable(ModConfig.hideHudOnF1 ? "better-biome-display.f1_hide" : "better-biome-display.f1_show"));
            addDrawableChild(f1Toggle);
            allWidgets.add(f1Toggle);
        }
    }

    private void updateAlignButtonsActive() {
        for (Element e : stageWidgets) {
            if (e instanceof ButtonWidget btn) {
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
        ButtonWidget cancelBtn = ButtonWidget.builder(Text.translatable("better-biome-display.button.cancel"), b -> {
            if (domainMode) {
                // 领域模式取消：还原领域三套参数（字体/背景/音效）到本次设置会话开始时的快照，不保存
                if (domain != null) {
                    SettingsEditSession.restoreDomain(domain);
                    HudRenderer.reloadCustomFont();
                    HudRenderer.markConfigDirty();
                }
                SettingsEditSession.end();
                if (fontSizeInput != null) fontSizeInput.setText(String.valueOf(getCurrentConfig().getFontSize()));
                close();
                return;
            }
            // 全局模式取消：还原三模块全部全局配置到会话快照
            SettingsEditSession.restoreGlobal();
            HudRenderer.reloadCustomFont();
            ModConfig.syncToGlobal();
            SettingsEditSession.end();
            if (fontSizeInput != null) fontSizeInput.setText(String.valueOf(getCurrentConfig().getFontSize()));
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
        if (domainMode) {
            // 参数还没下载完 → 不做保存（否则会用默认值覆盖服务端真实参数），只提示并关闭
            if (paramsMissing) {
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
            // 领域模式确认：领域参数已通过 config 直接修改，保存到领域管理器并同步服务器持久化
            if (domain != null) {
                // 点确认时文本框可能还在焦点中（未回车/未点空白）：先应用字号输入（夹范围/非法回原值）
                if (fontSizeInput != null) validateFontSize();
                // 用户**没手动选过字体**（整次设置会话都没选过）→ 还原成打开时的值。
                // 本地没有该字体时，界面/渲染可能把 selectedFont 回退成别的值，
                // 不能就这么写回服务端（会改坏别人的领域）。
                if (!fontTouched && config != null) {
                    ModConfig.BiomeDisplayConfig sessionText = SettingsEditSession.getDomainTextSnapshot();
                    if (sessionText != null) {
                        config.selectedFont = sessionText.selectedFont;
                        config.selectedFontFromLibrary = sessionText.selectedFontFromLibrary;
                    } else if (originalConfig != null) {
                        config.selectedFont = originalConfig.selectedFont;
                        config.selectedFontFromLibrary = originalConfig.selectedFontFromLibrary;
                    }
                }

                // **整次设置会话三个模块都没改动就不发保存**：避免用一份没动过的快照去整体覆盖服务端
                if (!SettingsEditSession.domainEdited(domain)) {
                    HudRenderer.reloadCustomFont();
                    SettingsEditSession.end();
                    close();
                    return;
                }

                DomainManager.put(domain);
                com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendCreateUpdate(
                        domain, com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_PARAMS);
                HudRenderer.reloadCustomFont();
                // 保存后：若引用了"非资源库的本地文件"且服务器为限制模式，仅提示本玩家（消息栏）
                com.example.darksoulsstylepatch.domain.client.DomainResourceManager.warnLocalRefsOnDomainSaved(domain);
            }
            SettingsEditSession.end();
            close();
            return;
        }
        validateFontSize();
        ModConfig.syncToGlobal();
        SettingsEditSession.end();
        close();
    }

    // ESC 键：与确认按钮一致，保存后退出（领域/全局均触发重置逻辑）
    @Override
    public boolean keyPressed(KeyInput keyInput) {
        if (keyInput.key() == InputUtil.GLFW_KEY_ESCAPE) {
            confirmAndClose();
            return true;
        }
        return super.keyPressed(keyInput);
    }

    /**
     * 当前参数和"打开界面时的快照"有没有差异。
     *
     * 没有差异 → 不发保存请求：避免"只是打开看一眼"就把别人领域的数据整体覆盖一遍。
     */
    private boolean hasConfigChanged() {
        if (originalConfig == null || config == null) return true;
        try {
            com.google.gson.Gson g = new com.google.gson.Gson();
            return !g.toJson(config).equals(g.toJson(originalConfig));
        } catch (Exception e) {
            // 比较失败 → 保守处理，照常保存
            return true;
        }
    }

    // 验证字号输入
    private void validateFontSize() {
        try {
            int size = Integer.parseInt(fontSizeInput.getText());
            size = Math.max(0, Math.min(1000, size));
            getCurrentConfig().setFontSize(size);
            fontSizeInput.setText(String.valueOf(size));
        } catch (NumberFormatException e) {
            fontSizeInput.setText(String.valueOf(getCurrentConfig().getFontSize()));
        }
    }

    // 获取当前模块的字体名称
    private String getCurrentModuleFont() {
        if (domainMode) {
            return config.selectedFont;
        }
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
        if (domainMode) {
            config.selectedFont = fontName;
            return;
        }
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

    // 记录/读取当前模块字体是否来自资源库（同名时用于区分来源；不影响下拉显示）
    private void setCurrentModuleFontFromLibrary(boolean value) {
        if (domainMode) {
            config.selectedFontFromLibrary = value;
            return;
        }
        if (isBiomeModule) {
            ModConfig.biomeDisplayConfig.selectedFontFromLibrary = value;
        } else if (!selectedDimensionId.isEmpty()) {
            for (var custom : ModConfig.dimensionDisplayConfig.customDimensionConfigs) {
                if (selectedDimensionId.equals(custom.dimensionId)) {
                    custom.config.selectedFontFromLibrary = value;
                    return;
                }
            }
        } else {
            ModConfig.dimensionDisplayConfig.selectedFontFromLibrary = value;
        }
    }

    // 获取当前模块的字体分辨率
    private int getCurrentModuleFontResolution() {
        if (domainMode) {
            return config.fontResolution;
        }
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
        if (domainMode) {
            config.fontResolution = resolution;
            return;
        }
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

    // ===== 领域模式：字体清晰度 / 描边 滑块的可用状态（随"字体就绪 / 来源 / 切换领域"实时刷新） =====
    private PreciseSliderWidget fontResolutionSliderRef;
    private PreciseSliderWidget outlineSliderRef;
    private long lastFontSliderRefreshMs = 0L;
    /** 只在"本地字体尚未就绪（正在下载）"这个临时状态为 true → 才需要每秒重试；其余情况零轮询。 */
    private boolean fontSlidersWaitingForFont = false;
    /**
     * 清晰度/描边拖动时**不要每变一格就重光栅化字体**（STB native 连续调用会把 native 堆写坏 → 随机崩溃）。
     * 记录"最后一次变化 + 400ms"，到点在 render 里只重载一次。
     */
    private long pendingFontReloadAtMs = 0L;

    /** "打开界面按需补齐资源"的节流时间戳：最少 1 秒一次，且**拖动清晰度/描边期间一律不补**。 */
    private long lastDomainEnsureMs = 0L;

    /** 当前参数对应贴图的"续传"状态：与"当前在哪个模块"无关，保证切模块也能下完。 */
    private String previewTexRetryName = null;
    private int previewTexRetryCount = 0;
    private long previewTexRetryNextMs = 0L;
    /** "字体贴图绘制中…"提示的最迟清除时间（暂停世界时贴图可能到不了位 → 到点无条件清空 ✗）。 */
    private long previewHintClearAtMs = 0L;

    /**
     * 规格四"**用字体就现画**"：当前（**可能还没保存的**）参数对应的贴图名。
     * 公式必须与 `DomainResourceManager.domainTextureName` 完全一致（否则服务端画的与客户端要的对不上）。
     */
    private String currentPreviewTextureName() {
        if (!domainMode || domain == null || domain.textConfig == null) return null;
        String f = domain.textConfig.getSelectedFont();
        if (f == null || f.isEmpty() || "默认".equals(f)) return null;
        boolean fromLibrary = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                domain.textConfig.selectedFontFromLibrary,
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT, f);
        String uploader = domain.textConfig.fontUploader == null ? "" : domain.textConfig.fontUploader;
        return com.example.darksoulsstylepatch.domain.client.DomainResourceManager.textureNameFor(
                domain.name == null || domain.name.isEmpty() ? "(未命名)" : domain.name,
                f, uploader, fromLibrary,
                domain.textConfig.getFontResolution(), domain.textConfig.getOutlineWidth());
    }

    /**
     * 请服务端按当前参数**现画一张**贴图（点选字体 / 清晰度停稳 / 描边停稳时调用；有防抖，不会每帧发）。
     * **本地已有"同参数"贴图缓存 → 直接不发请求**：预览就用本地缓存显示，服务端不必重画一遍。
     * （服务端只在"保存领域"时再确认一次：没有同参数贴图才画一张并引用。）
     */
    private void requestPreviewFontTexture() {
        String texName = currentPreviewTextureName();
        if (texName == null) return;
        try {
            if (com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findClientResource(
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT_TEXTURE,
                    texName) != null) {
                return; // 本地已有同参数缓存 → 直接用本地那张
            }
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendPreviewTextureRequest(domain);
            // 行动栏提示：**只有"真的要去绘制"时才提示**（本地已有同参数缓存时，上面已提前 return ✗ → 不提示 ✔）
            previewTexRetryName = texName;
            previewTexRetryCount = 1;    // 标记"提示已发"：贴图到位时清空 ✔
            // 暂停世界时贴图可能一直不到位 → 3 秒后无条件清掉提示（不依赖世界 tick ✗）
            previewHintClearAtMs = System.currentTimeMillis() + 3000L;
            if (client != null && client.player != null) {
                client.player.sendMessage(Text.literal("字体贴图绘制中…"), true);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 每帧：确保"当前参数对应的贴图"在本地（缺失才请求；服务端没有会现画，画好即自动下载显示）。
     * 内部有"已请求/重试节流"去重，重复调用零开销。
     */
    private void ensureCurrentPreviewTexture() {
        String texName = currentPreviewTextureName();
        if (texName == null) return;
        try {
            com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureFontTexture(texName);
        } catch (Exception ignored) {
        }
    }

    /**
     * 贴图"续传"（每帧调用，开销极小）：
     * · **与"当前在哪个模块"无关** → 切到字体/背景/音效任何模块，都会继续把这张贴图下到本地
     *   （以前只在字体页推进 → 切模块就断 ✗）；
     * · 拖动清晰度/描边期间**不做**（那时参数每格在变，属于"停稳后才做的事"）；
     * · 每秒最多一次、最多 8 次（服务端没有会现画，画好即被这里拿到）。
     */
    private void tickPreviewTextureRetry() {
        // 提示兜底：到点就清（打开界面会暂停世界 ✗ → 贴图可能长时间不到位，不能让提示一直挂着 ✗）
        if (previewHintClearAtMs > 0 && System.currentTimeMillis() >= previewHintClearAtMs) {
            previewHintClearAtMs = 0L;
            try {
                if (client != null && client.player != null) {
                    client.player.sendMessage(Text.literal(""), true);
                }
            } catch (Exception ignored) {
            }
        }
        if (!domainMode || domain == null) return;
        if (pendingFontReloadAtMs != 0) return; // 拖动中不推进
        String texName = currentPreviewTextureName();
        if (texName == null) {
            previewTexRetryName = null;
            previewTexRetryCount = 0;
            return;
        }
        if (!texName.equals(previewTexRetryName)) {
            previewTexRetryName = texName;
            previewTexRetryCount = 0;
            previewTexRetryNextMs = 0L;
        }
        // 已经在本地 → 收工，并清掉行动栏"字体贴图绘制中…"（避免提示一直挂着）
        if (com.example.darksoulsstylepatch.domain.client.DomainResourceManager.findClientResource(
                com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT_TEXTURE,
                texName) != null) {
            if (previewTexRetryCount > 0) {
                try {
                    if (client != null && client.player != null) {
                        client.player.sendMessage(Text.literal(""), true); // 空消息 = 清空行动栏
                    }
                } catch (Exception ignored) {
                }
            }
            previewTexRetryCount = 0;
            return;
        }
        long now = System.currentTimeMillis();
        if (now < previewTexRetryNextMs || previewTexRetryCount >= 8) return;
        previewTexRetryCount++;
        previewTexRetryNextMs = now + 1000L;
        try {
            com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureFontTexture(texName);
        } catch (Exception ignored) {
        }
    }

    /**
     * 领域模式下实时刷新"字体清晰度 / 描边"两个滑块的可用状态。
     * 规则：
     * - 领域字体是**资源库来源** → 本地不需要 TTF（领域名贴图由服务端生成）→ **始终可调**（限制模式用库字体也一样）；
     * - 领域字体是**本地来源** → TTF 就绪才可调；没就绪（还在下载）先禁用，**下载完成后自动启用**；
     * - 非领域模式 / 默认字体 → 可调（原行为，不动）。
     * 以前只在建界面时算一次、且只禁用不恢复 → 会出现"资源库字体被误判无字体库""切领域不变化"。
     */
    private void refreshFontSliderAvailability() {
        if (!domainMode || domain == null || domain.textConfig == null) return;
        if (fontResolutionSliderRef == null && outlineSliderRef == null) return;
        String sf = domain.textConfig.getSelectedFont();
        boolean useFont = sf != null && !sf.isEmpty() && !"默认".equals(sf);
        boolean adjustable = true;
        if (useFont) {
            // ③ 有字体贴图 → **根本不去碰本地字体**（不加载 TTF、不读盘、不报"字体文件不存在"），直接判定可调
            boolean hasTexture = com.example.darksoulsstylepatch.domain.client.DomainHudManager.hasDomainTexture(domain);
            if (!hasTexture) {
                // 没有贴图（例如贴图还在生成 / 本地字体来源）→ 才需要本地字体；此时加载失败也只是回退默认字体
                HudRenderer.ensureFontLoaded(sf, domain.textConfig.getFontResolution());
            }
            boolean fromLibrary = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.resolveLibraryOrigin(
                    domain.textConfig.selectedFontFromLibrary,
                    com.example.darksoulsstylepatch.domain.network.DomainPayloads.ResourceType.FONT, sf);
            // 有贴图 → 一定可调；否则：库来源可调 / 本地字体就绪才可调
            adjustable = hasTexture || fromLibrary || HudRenderer.isCustomFontRendererAvailable();
        }
        if (fontResolutionSliderRef != null) {
            fontResolutionSliderRef.active = adjustable;
            Text base = Text.translatable("better-biome-display.font_resolution", getCurrentModuleFontResolution());
            fontResolutionSliderRef.setMessage(adjustable ? base
                    : base.copy().append(Text.literal(" (无字体库)")));
        }
        if (outlineSliderRef != null) {
            outlineSliderRef.active = adjustable;
            Text base = Text.translatable("better-biome-display.outline_width", getCurrentConfig().getOutlineWidth());
            outlineSliderRef.setMessage(adjustable ? base
                    : base.copy().append(Text.literal(" (无字体库)")));
        }
        // 只有"本地字体尚未就绪（下载中）"这一临时状态才需要继续重试；
        // 其余情况完全由事件驱动（切领域 / 换字体 / 打开界面 / 改清晰度），不做任何轮询。
        fontSlidersWaitingForFont = useFont && !adjustable;
    }

    // ========== 渲染方法（同时显示三个模块的预览） ==========
    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        // ========== 问题3：字体实时监测（界面没隐藏时每隔1秒检查一次） ==========
        if (!isInterfaceHidden) {
            long currentTime = System.currentTimeMillis();
            if (currentTime - lastFontCheckTime >= FONT_CHECK_INTERVAL) {
                lastFontCheckTime = currentTime;
                checkFontFolderChanges();
            }
        }
        // 清晰度/描边拖动停稳（400ms 无变化）→ 只重载一次字体（避免拖动中每格都重光栅化 → native 崩溃）
        if (pendingFontReloadAtMs > 0 && System.currentTimeMillis() >= pendingFontReloadAtMs) {
            pendingFontReloadAtMs = 0;
            HudRenderer.freezeFontReload = false; // 松手/停稳 → 解冻，允许真正重载一次
            HudRenderer.invalidateFontState();
            HudRenderer.reloadCustomFont();
            // 规格四"用字体就现画"：参数**停稳 1.25 秒**后，才①请服务端现画、②把贴图拉到本地
            // （拖动过程中不发请求 → 真正做到"停一格画一张"，不再每帧请求把防抖掩盖掉）
            requestPreviewFontTexture();
            ensureCurrentPreviewTexture();
        }
        // 领域模式：平时**零轮询**（由"切领域 / 换字体 / 打开界面 / 改清晰度"事件驱动刷新）；
        // 只有"本地字体还没就绪（正在下载）"这一临时状态才每秒重试一次，就绪后自动停止。
        if (domainMode && fontSlidersWaitingForFont) {
            long nowMs = System.currentTimeMillis();
            if (nowMs - lastFontSliderRefreshMs >= 1000L) {
                lastFontSliderRefreshMs = nowMs;
                refreshFontSliderAvailability();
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

        // 再渲染界面控件（如果没隐藏）
        if (!isInterfaceHidden) {
            super.render(context, mouseX, mouseY, delta);
            updateRestrictPresetButtons();
            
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
            if (domainDropdown != null) {
                domainDropdown.renderDropdownOverlay(context, mouseX, mouseY, delta);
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
        return Text.translatable(domainMode ? "better-biome-display.help.domain.biome" : "better-biome-display.help.biome").getString();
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

    // ========== 问题3：检查字体文件夹变化 ==========
    private void checkFontFolderChanges() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            File fontFolder = new File(mc.runDirectory, "config/better-biome-display/fonts/");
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
                client.setScreen(this);
                isPreviewHudVisible = true;
            }
        } catch (Exception e) {
            System.err.println("[BBD] 检查字体文件夹变化时发生异常：" + e.getMessage());
        }
    }
    // ========== 渲染所有模块的预览 ==========
    private void renderAllModulePreviews(DrawContext context) {
        int screenCenterX = this.width / 2;
        int screenCenterY = this.height / 2;

        if (domainMode) {
            // 领域模式：只渲染当前领域的背景 + 字体 HUD（不显示群系/维度内容）
            if (domain != null) {
                if (domain.backgroundConfig != null) {
                    renderBackgroundPreview(context, screenCenterX, screenCenterY,
                            domain.backgroundConfig, false);
                }
                if (domain.textConfig != null) {
                    // 打开领域设置界面：**没缓存就补齐**（下载背景/音效/贴图；缺字体贴图时下面会请求现画）
                    // —— 本地已有就什么都不做（内部有去重，不会重复请求）
                    // 防高频（关键）：
                    //  ① 拖动清晰度/描边期间**一律不补**（那时参数每格都在变，会按每一格的新参数去请求/
                    //     下载/建纹理 → 预览实时变化 + 反复建纹理崩 native）；
                    //  ② **本次进服只做一轮**：打开界面补齐一轮（下载缺失的背景/音效/字体贴图）后就不再
                    //     常驻占用性能，直到退出服务器（resetServerSession）才重置。
                    // 与"哪个模块"无关的贴图续传：没下完就每秒重试一次（切模块也不会被打断）
                    tickPreviewTextureRetry();
                    long ensureNow = System.currentTimeMillis();
                    if (!com.example.darksoulsstylepatch.domain.client.DomainResourceManager.isDomainSettingsEnsureDone()
                            && pendingFontReloadAtMs == 0
                            && ensureNow - lastDomainEnsureMs >= 1000L
                            && !com.example.darksoulsstylepatch.domain.client.DomainManager.getAll().isEmpty()) {
                        lastDomainEnsureMs = ensureNow;
                        try {
                            com.example.darksoulsstylepatch.domain.client.DomainResourceManager.ensureResources(domain);
                        } catch (Exception ignored) {
                        }
                        requestPreviewFontTexture();
                        com.example.darksoulsstylepatch.domain.client.DomainResourceManager.markDomainSettingsEnsureDone();
                    }
                    String domainName = domain.name == null || domain.name.isEmpty() ? "(未命名)" : domain.name;
                    String selectedFont = domain.textConfig.getSelectedFont();
                    boolean useCustomFont = selectedFont != null && !selectedFont.isEmpty()
                            && !"默认".equals(selectedFont);
                    // 与游戏内 HUD 同一规则（贴图优先）：
                    //   ① 字体贴图 ② 本地字体库 ③ 沿用上一次成功的贴图 ④ 逐字（默认字体）
                    ModConfig.Stage stage = getStageFromConfig(domain.textConfig);
                    boolean drew = false;
                    if (useCustomFont) {
                        drew = com.example.darksoulsstylepatch.domain.client.DomainHudManager
                                .renderDomainTexturePreviewIfAvailable(
                                        context, screenCenterX, screenCenterY, domain, domainName, stage);
                        if (!drew) {
                            // ② 本地字体库（玩家自己的字体，或双方都有的同名文件）
                            HudRenderer.ensureFontLoaded(selectedFont, domain.textConfig.getFontResolution());
                            if (!HudRenderer.isCustomFontRendererAvailable()) {
                                // ③ 贴图还没生成/下载完 且 本地没有该字体（限制模式下的库字体）
                                //    → 沿用上一次成功的贴图（旧参数形状），绝不空白
                                drew = com.example.darksoulsstylepatch.domain.client.DomainHudManager
                                        .renderLastGoodDomainTexturePreview(
                                                context, screenCenterX, screenCenterY, domain, domainName, stage);
                            }
                        }
                    }
                    if (!drew) {
                        // ④ 逐字渲染：本地字体已就绪 → 用本地字体；否则**回退默认字体**。
                        //   （不能把"加载不出来的字体名"传下去：那样 drawCustomFontString 会静默不画 → 预览空白）
                        boolean localFontReady = useCustomFont && HudRenderer.isCustomFontRendererAvailable();
                        renderModulePreview(context, screenCenterX, screenCenterY,
                                domain.textConfig,
                                Text.literal(domainName),
                                localFontReady ? selectedFont : "默认",
                                domain.textConfig.getFontResolution());
                    }
                }
            }
            return;
        }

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
    private void renderModulePreview(DrawContext context, int screenCenterX, int screenCenterY,
                                     Object configObj, Text displayText,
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
                drawPreviewText(context, displayText, drawLeft, drawTop, softShadowColor, 0, fontSizeScale, selectedFont, fontResolution);
                context.getMatrices().set(softShadowMatrix);
            }

            int shadowAlphaInt = Math.max(0, Math.min(255, (int)(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            shadowMatrix.set(context.getMatrices());
            float shadowOffsetX = (float) shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float) shadowY / fontSizeScale / 2.0f;
            context.getMatrices().translate(shadowOffsetX, shadowOffsetY);
            drawPreviewText(context, displayText, drawLeft, drawTop, shadowColor, 0, fontSizeScale, selectedFont, fontResolution);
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

    private void drawPreviewText(DrawContext context, Text text, float x, float y, int color) {
        drawPreviewText(context, text, x, y, color, 0, 1.0f, "", 0);
    }

    private void drawPreviewText(DrawContext context, Text text, float x, float y, int color, int outlineWidth, float fontSizeScale) {
        drawPreviewText(context, text, x, y, color, outlineWidth, fontSizeScale, "", 0);
    }

    private void drawPreviewText(DrawContext context, Text text, float x, float y, int color, int outlineWidth, float fontSizeScale, String selectedFont, int fontResolution) {
        String textStr = text.getString();
        TextRenderer defaultRenderer = textRenderer;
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
            context.drawText(defaultRenderer, text, (int) x, (int) y, color, false);
        }
    }

    // 获取当前群系名称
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

    // 获取当前维度名称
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
        // 拖动中途关界面 → 必须解冻，否则字体重载会被"永久冻结"
        HudRenderer.freezeFontReload = false;
        pendingFontReloadAtMs = 0;
    }

    @Override
    public void removed() {
        super.removed();
        HudRenderer.isInSettingsScreen = false;
        HudRenderer.stopPreviewAnimation();
        HudRenderer.freezeFontReload = false;
        pendingFontReloadAtMs = 0;
    }

    // ========== 精确滑块组件 ==========
    private abstract static class PreciseSliderWidget extends SliderWidget {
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

        // 左右键精确微调（1单位）
        @Override
        public boolean keyPressed(KeyInput keyInput) {
            int keyCode = keyInput.key();
            if (keyCode == InputUtil.GLFW_KEY_LEFT) {
                // 向左：减1单位
                double currentVal = getActualValue();
                double newVal = Math.max(minValue, currentVal - 1);
                this.value = (newVal - minValue) / (maxValue - minValue);
                updateMessage();
                applyValue();
                return true;
            } else if (keyCode == InputUtil.GLFW_KEY_RIGHT) {
                // 向右：加1单位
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

