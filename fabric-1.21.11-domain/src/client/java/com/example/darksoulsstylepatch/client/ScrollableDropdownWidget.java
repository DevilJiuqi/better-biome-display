package com.example.darksoulsstylepatch.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.screen.narration.NarrationMessageBuilder;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.List;
import java.util.function.Consumer;

/**
 * 带滚动条的下拉选择框
 * 适配14px小按钮高度
 * 修复点击不灵敏问题
 * 兼容Fabric API 1.21.11新版输入系统
 * ✅ 终极修复：重写isMouseOver()，展开时包含选项区域
 * ✅ 终极修复：删除所有多余的坐标转换，直接使用Click对象返回的坐标
 * ✅ 修复：文本颜色添加alpha通道，解决完全透明问题
 */
public class ScrollableDropdownWidget extends ClickableWidget {
    private final List<String> options; // 选项列表
    private final Consumer<String> onSelect; // 选择回调
    /** 可选：按下标回调（index, 选项文本）。仅用于"记录该选项来自哪一分组"，不影响显示。 */
    private java.util.function.BiConsumer<Integer, String> indexedSelectCallback;
    private boolean isOpen = false; // 是否展开
    private int scrollOffset = 0; // 滚动偏移量
    private final int maxVisibleOptions = 4; // 最大可见选项数
    private boolean isDraggingScroll = false; // 是否拖动滚动条
    private float scrollProgress = 0.0f; // 滚动进度（0-1）
    
    private java.util.function.Predicate<String> hasStarMarker; // 判断选项是否有★标记的回调
    private java.util.function.Function<String, String> displayNameMapper; // 将选项值转换为显示名称的回调
    private java.util.function.Supplier<List<String>> refreshOptionsCallback; // 刷新选项列表的回调
    private java.util.function.Function<String, String> markerProvider; // 领域下拉等：为选项追加标记文本（如★）
    private java.util.function.IntPredicate starByIndex; // 资源库下拉：按选项索引标★（资源库项在上，优先于值匹配）

    // 控件尺寸（适配14px小按钮）
    private static final int OPTION_HEIGHT = 14; // 与按钮高度一致
    private static final int SCROLL_BAR_WIDTH = 6;
    private final int dropdownWidth;

    // 悬浮提示
    private String hoverTooltip = "";
    private boolean showTooltip = false;

    // ===== 超长文本 hover 横向滚动 =====
    private static final long HOVER_KEY_BUTTON = 0L;
    private static final long HOVER_KEY_ROW_BASE = 1000000L;
    private static final double SCROLL_SPEED_PX_PER_MS = 0.015; // 15px/秒（原 60px/秒 的 0.25 倍，更舒缓）
    private static final long HOVER_WAIT_MS = 150;              // 悬停停留后开始滚动
    private long activeHoverKey = Long.MIN_VALUE;
    private long activeHoverStartMs = 0;

    public ScrollableDropdownWidget(int x, int y, int width, int height, Text message, List<String> options, Consumer<String> onSelect) {
        super(x, y, width, height, message);
        this.dropdownWidth = width;
        this.options = options;
        this.onSelect = onSelect;
        this.hasStarMarker = s -> false;
        this.displayNameMapper = s -> s;
    }

    public ScrollableDropdownWidget(int x, int y, int width, int height, Text message, List<String> options, 
                                    Consumer<String> onSelect, java.util.function.Predicate<String> hasStarMarker) {
        super(x, y, width, height, message);
        this.dropdownWidth = width;
        this.options = options;
        this.onSelect = onSelect;
        this.hasStarMarker = hasStarMarker != null ? hasStarMarker : s -> false;
        this.displayNameMapper = s -> s;
    }
    
    public ScrollableDropdownWidget(int x, int y, int width, int height, Text message, List<String> options, 
                                    Consumer<String> onSelect, java.util.function.Predicate<String> hasStarMarker,
                                    java.util.function.Function<String, String> displayNameMapper) {
        super(x, y, width, height, message);
        this.dropdownWidth = width;
        this.options = options;
        this.onSelect = onSelect;
        this.hasStarMarker = hasStarMarker != null ? hasStarMarker : s -> false;
        this.displayNameMapper = displayNameMapper != null ? displayNameMapper : s -> s;
    }
    
    public String getSelectedOption() {
        return this.getMessage().getString();
    }

    /** 为选项行追加标记文本（如他人分享领域的★）。传入 null 或返回空则不显示标记。 */
    public void setMarkerProvider(java.util.function.Function<String, String> markerProvider) {
        this.markerProvider = markerProvider;
    }

    /**
     * 选择框（收起状态）标志的**显式来源**：返回非 null 时以它为准（空串=不显示），
     * 返回 null = 退回下面的默认判定（markerProvider / starByIndex / hasStarMarker）。
     * 用途：同名（资源库有个"仿宋"、本地也有个"仿宋"）时，光按名字/下标分不清选的是哪个，
     * 必须按"实际记录的来源"（selectedFontFromLibrary 等）来标。
     */
    private java.util.function.Supplier<String> closedMarkerSupplier;

    public void setClosedMarkerSupplier(java.util.function.Supplier<String> supplier) {
        this.closedMarkerSupplier = supplier;
    }

    /**
     * 按选项索引决定是否显示★标记（用于"资源库文件(★)在上、本地文件在下"的分组下拉）。
     * 设置后优先于值匹配的 hasStarMarker（同名文件分处两区也能正确只给资源库项标星）。
     */
    public void setStarByIndex(java.util.function.IntPredicate starByIndex) {
        this.starByIndex = starByIndex;
    }

    /**
     * 设置"按下标选择回调"：点击某选项时额外回调 (index, 文本)。
     * 仅用于让调用方知道"用户点的是第几项（属于哪一分组）"，不改变任何显示/列表行为。
     */
    public void setIndexedSelectCallback(java.util.function.BiConsumer<Integer, String> callback) {
        this.indexedSelectCallback = callback;
    }
    
    public void setRefreshOptionsCallback(java.util.function.Supplier<List<String>> callback) {
        this.refreshOptionsCallback = callback;
    }

    // ✅ 核心修复：重写isMouseOver()，展开时包含整个下拉列表区域
    @Override
    public boolean isMouseOver(double mouseX, double mouseY) {
        if (!this.visible || !this.active) {
            return false;
        }
        // 当展开时，检查主按钮 + 所有可见选项的区域
        if (this.isOpen) {
            int visibleOptions = Math.min(maxVisibleOptions, options.size());
            int totalHeight = this.height + visibleOptions * OPTION_HEIGHT;
            return mouseX >= this.getX() && mouseX <= this.getX() + this.dropdownWidth &&
                    mouseY >= this.getY() && mouseY <= this.getY() + totalHeight;
        }
        // 未展开时，只检查主按钮区域
        return mouseX >= this.getX() && mouseX <= this.getX() + this.width &&
                mouseY >= this.getY() && mouseY <= this.getY() + this.height;
    }

    // 必须实现的抽象方法
    @Override
    protected void appendClickableNarrations(NarrationMessageBuilder builder) {
        this.appendDefaultNarrations(builder);
    }

    // ✅ 终极修复：直接使用Click对象返回的坐标，不再进行任何转换
    @Override
    public boolean mouseClicked(Click click, boolean bl) {
        // 禁用状态下不响应点击（防止父类 active=false 但下拉仍能打开）
        if (!this.active) {
            return false;
        }
        double mouseX = click.x();
        double mouseY = click.y();

        // 点击主按钮：展开/收起（只检查主按钮区域，不包括选项区域）
        if (!this.isOpen && mouseX >= this.getX() && mouseX <= this.getX() + this.width &&
                mouseY >= this.getY() && mouseY <= this.getY() + this.height) {
            if (refreshOptionsCallback != null) {
                List<String> newOptions = refreshOptionsCallback.get();
                if (newOptions != null) {
                    this.options.clear();
                    this.options.addAll(newOptions);
                }
            }
            this.isOpen = !this.isOpen;
            this.scrollOffset = 0;
            this.scrollProgress = 0.0f;
            return true;
        }

        // 展开状态下处理选项点击和滚动条
        if (this.isOpen) {
            // 点击主按钮区域：收起下拉框
            if (mouseX >= this.getX() && mouseX <= this.getX() + this.width &&
                    mouseY >= this.getY() && mouseY <= this.getY() + this.height) {
                this.isOpen = false;
                return true;
            }
            int scrollBarX = this.getX() + this.dropdownWidth - SCROLL_BAR_WIDTH;
            int scrollBarY = this.getY() + this.height;
            int scrollBarHeight = maxVisibleOptions * OPTION_HEIGHT;

            // 处理滚动条点击
            if (mouseX >= scrollBarX && mouseX <= scrollBarX + SCROLL_BAR_WIDTH &&
                    mouseY >= scrollBarY && mouseY <= scrollBarY + scrollBarHeight) {
                this.isDraggingScroll = true;
                updateScrollFromMouse(mouseY, scrollBarY, scrollBarHeight);
                return true;
            }

            // 处理选项点击
            int visibleOptions = Math.min(maxVisibleOptions, options.size());
            for (int i = 0; i < visibleOptions; i++) {
                int optionIndex = i + scrollOffset;
                if (optionIndex >= options.size()) break;

                int optionY = this.getY() + this.height + OPTION_HEIGHT * i;
                if (mouseY >= optionY && mouseY <= optionY + OPTION_HEIGHT &&
                        mouseX >= this.getX() && mouseX <= this.getX() + this.dropdownWidth - SCROLL_BAR_WIDTH) {
                    // 选择选项
                    String selected = options.get(optionIndex);
                    this.onSelect.accept(selected);
                    if (this.indexedSelectCallback != null) {
                        this.indexedSelectCallback.accept(optionIndex, selected);
                    }
                    this.setMessage(Text.literal(selected));
                    this.isOpen = false;
                    return true;
                }
            }

            // 点击下拉框外的任何地方自动收起
            this.isOpen = false;
            return false;
        }

        return super.mouseClicked(click, bl);
    }

    // ✅ 终极修复：直接使用Click对象返回的坐标，不再进行任何转换
    @Override
    public boolean mouseDragged(Click click, double deltaX, double deltaY) {
        if (this.isDraggingScroll && this.isOpen) {
            double mouseY = click.y();

            int scrollBarY = this.getY() + this.height;
            int scrollBarHeight = maxVisibleOptions * OPTION_HEIGHT;
            updateScrollFromMouse(mouseY, scrollBarY, scrollBarHeight);
            return true;
        }
        return super.mouseDragged(click, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(Click click) {
        this.isDraggingScroll = false;
        return super.mouseReleased(click);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (this.isOpen && isMouseOver(mouseX, mouseY)) {
            // 滚轮向上滚动：向上翻页
            // 滚轮向下滚动：向下翻页
            int scrollStep = (int) Math.signum(verticalAmount);
            this.scrollOffset = MathHelper.clamp(this.scrollOffset - scrollStep, 0, Math.max(0, options.size() - maxVisibleOptions));
            updateScrollProgress();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    protected void renderWidget(DrawContext context, int mouseX, int mouseY, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();

        // 绘制主按钮背景（半透明）
        context.fill(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0xCC1E1E1E);
        // 绘制按钮边框
        drawBorder(context, this.getX(), this.getY(), this.width, this.height, 0xFFFFFFFF);
        // 按钮文本（垂直居中，支持截断）
        String buttonText = this.getMessage().getString();
        int maxTextWidth = this.width - 20;
        boolean buttonHovered = mouseX >= this.getX() && mouseX <= this.getX() + this.width &&
                mouseY >= this.getY() && mouseY <= this.getY() + this.height;
        int textTop = this.getY() + (this.height - mc.textRenderer.fontHeight) / 2;
        if (buttonHovered && mc.textRenderer.getWidth(buttonText) > maxTextWidth) {
            // 超长且鼠标悬停：整体文字在可视区内平滑左右平移
            drawHoverScrollText(context, mc.textRenderer, buttonText,
                    this.getX() + 4, textTop, maxTextWidth, HOVER_KEY_BUTTON);
        } else {
            String displayedText = mc.textRenderer.trimToWidth(buttonText, maxTextWidth);
            if (!displayedText.equals(buttonText)) {
                displayedText = mc.textRenderer.trimToWidth(buttonText, maxTextWidth - mc.textRenderer.getWidth("...")) + "...";
            }
            context.drawText(mc.textRenderer, Text.literal(displayedText),
                    this.getX() + 4, textTop, 0xFFFFFFFF, false);
        }

        // 下拉箭头（垂直居中）
        String arrow = this.isOpen ? "▲" : "▼";
        context.drawText(mc.textRenderer, Text.literal(arrow),
                this.getX() + this.width - 12, this.getY() + (this.height - mc.textRenderer.fontHeight) / 2,
                0xFFFFFFFF, false);

        // 选择框（收起状态）也显示当前选中项的标志，画在**箭头左侧**：与下拉列表里的标志一致，
        // 且不占用/不改变文件名本身的位置。
        // 三种来源都覆盖：markerProvider（领域下拉的 ★/☆）→ starByIndex（资源库分组）→ hasStarMarker（按值匹配）。
        String buttonMarker = null;
        if (closedMarkerSupplier != null) {
            // 显式来源：同名本地文件 vs 资源库文件靠"实际记录的来源"区分（返回 null = 用下面的默认判定）
            buttonMarker = closedMarkerSupplier.get();
        }
        if (buttonMarker == null) {
            if (markerProvider != null) {
                buttonMarker = markerProvider.apply(this.getMessage().getString());
            } else {
                int curIdx = options.indexOf(this.getMessage().getString());
                boolean star = (starByIndex != null && curIdx >= 0)
                        ? starByIndex.test(curIdx)
                        : hasStarMarker.test(this.getMessage().getString());
                buttonMarker = star ? "★" : "";
            }
        }
        if (buttonMarker != null && !buttonMarker.isEmpty()) {
            context.drawText(mc.textRenderer, Text.literal(buttonMarker),
                    this.getX() + this.width - 22,
                    this.getY() + (this.height - mc.textRenderer.fontHeight) / 2,
                    0xFFFFFFFF, false);
        }

        // 按钮悬浮提示（超长未完全显示时显示完整名）
        if (buttonHovered && mc.textRenderer.getWidth(buttonText) > maxTextWidth) {
            this.showTooltip = true;
            this.hoverTooltip = buttonText;
        } else {
            this.showTooltip = false;
        }
    }

    // 资源库清单 / 预设列表版本号：变化时自动重建选项
    private long lastRefreshVersion = Long.MIN_VALUE;
    private long lastPresetVersion = Long.MIN_VALUE;

    /**
     * 版本变化（服务器资源库清单更新 / 预设重新加载）时自动重建选项列表。
     * 放在每帧渲染入口：清单一到、限制模式切换预设目录后，下拉列表立即刷新，
     * 既不依赖"展开下拉"，也无需注册/注销监听器（界面关闭不会残留引用）。
     */
    private void refreshOptionsIfVersionChanged() {
        if (refreshOptionsCallback == null) return;
        long libVersion = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getLibraryVersion();
        long presetVersion = com.example.darksoulsstylepatch.config.ModConfig.getPresetsVersion();
        if (libVersion == lastRefreshVersion && presetVersion == lastPresetVersion) return;
        try {
            List<String> newOptions = refreshOptionsCallback.get();
            if (newOptions != null) {
                this.options.clear();
                this.options.addAll(newOptions);
            }
        } catch (Exception e) {
            System.err.println("[BBD] 刷新下拉选项失败：" + e.getMessage());
        }
        // 回调内部可能又改了版本（如预设回调里会 loadPresets），以回调后的版本为准，避免每帧重建
        lastRefreshVersion = com.example.darksoulsstylepatch.domain.client.DomainResourceManager.getLibraryVersion();
        lastPresetVersion = com.example.darksoulsstylepatch.config.ModConfig.getPresetsVersion();
    }

    public void renderDropdownOverlay(DrawContext context, int mouseX, int mouseY, float delta) {
        refreshOptionsIfVersionChanged();
        if (this.isOpen) {
            renderDropdownList(context, mouseX, mouseY, delta);
        }
    }

    private void renderDropdownList(DrawContext context, int mouseX, int mouseY, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int visibleOptions = Math.min(maxVisibleOptions, options.size());
        int dropdownHeight = visibleOptions * OPTION_HEIGHT;

        // 绘制下拉背景（半透明）
        context.fill(this.getX(), this.getY() + this.height,
                this.getX() + dropdownWidth, this.getY() + this.height + dropdownHeight,
                0xCC1E1E1E);
        // 绘制下拉框边框
        drawBorder(context, this.getX(), this.getY() + this.height,
                dropdownWidth, dropdownHeight, 0xFFFFFFFF);

        // 绘制选项（文字垂直居中，支持截断）
        for (int i = 0; i < visibleOptions; i++) {
            int optionIndex = i + scrollOffset;
            if (optionIndex >= options.size()) break;

            String option = options.get(optionIndex);
            int optionY = this.getY() + this.height + OPTION_HEIGHT * i;

            // 高亮鼠标悬停的选项
            boolean isHovered = mouseX >= this.getX() && mouseX <= this.getX() + dropdownWidth - SCROLL_BAR_WIDTH &&
                    mouseY >= optionY && mouseY <= optionY + OPTION_HEIGHT;
            if (isHovered) {
                context.fill(this.getX(), optionY,
                        this.getX() + dropdownWidth - SCROLL_BAR_WIDTH, optionY + OPTION_HEIGHT,
                        0xFF404040);
            }

            // 选项文本：超长且鼠标悬停该行时整体文字平滑左右平移，否则截断
            String displayName = displayNameMapper.apply(option);
            // markerProvider（领域下拉的★等标记）追加到显示文本之后
            String markerText = markerProvider == null ? null : markerProvider.apply(option);
            String rowText = (markerText == null || markerText.isEmpty()) ? displayName : displayName + " " + markerText;
            int optionMaxWidth = dropdownWidth - SCROLL_BAR_WIDTH - 20;
            int optionTextTop = optionY + (OPTION_HEIGHT - mc.textRenderer.fontHeight) / 2;
            if (isHovered && mc.textRenderer.getWidth(rowText) > optionMaxWidth) {
                drawHoverScrollText(context, mc.textRenderer, rowText,
                        this.getX() + 4, optionTextTop, optionMaxWidth, HOVER_KEY_ROW_BASE + optionIndex);
            } else {
                String displayedOption = mc.textRenderer.trimToWidth(rowText, optionMaxWidth);
                if (!displayedOption.equals(rowText)) {
                    displayedOption = mc.textRenderer.trimToWidth(rowText, optionMaxWidth - mc.textRenderer.getWidth("...")) + "...";
                }
                context.drawText(mc.textRenderer, Text.literal(displayedOption),
                        this.getX() + 4, optionTextTop, 0xFFFFFFFF, false);
            }

            // 在选项右侧绘制★标记（滚动条左边；与 markerProvider 互补的旧机制）
            // 若设置了 starByIndex（资源库分组），按索引判定，避免同名本地项被误标
            boolean shouldStar = (starByIndex != null) ? starByIndex.test(optionIndex) : hasStarMarker.test(option);
            if (shouldStar) {
                int starX = this.getX() + dropdownWidth - SCROLL_BAR_WIDTH - 16;
                context.drawText(mc.textRenderer, Text.literal("★"),
                        starX, optionY + (OPTION_HEIGHT - mc.textRenderer.fontHeight) / 2,
                        0xFFFFFFFF, false);
            }

            // 选项悬浮提示（超长未完全显示时显示完整名）
            if (isHovered && mc.textRenderer.getWidth(rowText) > optionMaxWidth) {
                this.showTooltip = true;
                this.hoverTooltip = rowText;
            }
        }

        // 绘制滚动条（仅当选项数超过最大可见数时）
        if (options.size() > maxVisibleOptions) {
            int scrollBarX = this.getX() + dropdownWidth - SCROLL_BAR_WIDTH;
            int scrollBarY = this.getY() + this.height;
            int scrollBarHeight = maxVisibleOptions * OPTION_HEIGHT;

            // 滚动条背景
            context.fill(scrollBarX, scrollBarY,
                    scrollBarX + SCROLL_BAR_WIDTH, scrollBarY + scrollBarHeight,
                    0xFF333333);

            // 滚动条滑块
            int sliderHeight = Math.max(10, (int)(scrollBarHeight * ((float)maxVisibleOptions / options.size())));
            int sliderY = scrollBarY + (int)(scrollProgress * (scrollBarHeight - sliderHeight));

            // 滑块高亮（鼠标悬停或拖动时）
            int sliderColor;
            if (this.isDraggingScroll ||
                    (mouseX >= scrollBarX && mouseX <= scrollBarX + SCROLL_BAR_WIDTH &&
                            mouseY >= scrollBarY && mouseY <= scrollBarY + scrollBarHeight)) {
                sliderColor = 0xFF888888;
            } else {
                sliderColor = 0xFF666666;
            }

            context.fill(scrollBarX + 1, sliderY,
                    scrollBarX + SCROLL_BAR_WIDTH - 1, sliderY + sliderHeight,
                    sliderColor);
        }

        // 如果没有选项悬停，关闭提示
        boolean hasOptionHover = false;
        for (int i = 0; i < visibleOptions; i++) {
            int optionY = this.getY() + this.height + OPTION_HEIGHT * i;
            if (mouseX >= this.getX() && mouseX <= this.getX() + dropdownWidth - SCROLL_BAR_WIDTH &&
                    mouseY >= optionY && mouseY <= optionY + OPTION_HEIGHT) {
                hasOptionHover = true;
                break;
            }
        }
        if (!hasOptionHover && !isMouseOverButton(mouseX, mouseY)) {
            this.showTooltip = false;
        }
    }

    private boolean isMouseOverButton(double mouseX, double mouseY) {
        return mouseX >= this.getX() && mouseX <= this.getX() + this.width &&
                mouseY >= this.getY() && mouseY <= this.getY() + this.height;
    }

    private void renderTooltip(DrawContext context, String text, int mouseX, int mouseY) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int textWidth = mc.textRenderer.getWidth(text);
        int textHeight = mc.textRenderer.fontHeight;
        
        int tooltipX = mouseX + 8;
        int tooltipY = mouseY - textHeight - 4;
        
        if (tooltipX + textWidth + 8 > mc.getWindow().getScaledWidth()) {
            tooltipX = mouseX - textWidth - 8;
        }
        if (tooltipY < 0) {
            tooltipY = mouseY + 16;
        }
        
        // 绘制背景
        context.fill(tooltipX - 4, tooltipY - 4,
                tooltipX + textWidth + 4, tooltipY + textHeight + 4,
                0xFF000000);
        // 绘制边框
        drawBorder(context, tooltipX - 4, tooltipY - 4,
                textWidth + 8, textHeight + 8, 0xFFFFFFFF);
        // 绘制文本
        context.drawText(mc.textRenderer, text, tooltipX, tooltipY, 0xFFFFFFFF, false);
    }

    /**
     * hover 平滑横向平移：超长文本在鼠标悬停该条目后，整体文字在可视区内平滑左右往返平移
     *（类似设置滑块的滑动），而非逐字跳变。用 scissor 裁剪视口，超出部分不可见。
     * 同一实例同一时刻只跟踪一个滚动目标（按钮 key=0，选项行 key=HOVER_KEY_ROW_BASE+行号）。
     */
    private void drawHoverScrollText(DrawContext context, TextRenderer tr, String text,
                                     int viewX, int y, int viewW, long key) {
        int fullW = tr.getWidth(text);
        int overflow = fullW - viewW;
        if (overflow <= 0) {
            context.drawText(tr, Text.literal(text), viewX, y, 0xFFFFFFFF, false);
            return;
        }

        long now = System.currentTimeMillis();
        if (key != activeHoverKey) {
            activeHoverKey = key;
            activeHoverStartMs = now;
        }
        long t = now - activeHoverStartMs - HOVER_WAIT_MS;
        if (t < 0) t = 0;

        // 往返：文本从 viewX 开始向左平移 overflow 像素（末尾贴视口右缘）后折返
        double halfMs = overflow / SCROLL_SPEED_PX_PER_MS;
        long half = Math.max(1L, (long) halfMs);
        long phase = t % (2 * half);
        boolean forward = phase < half;
        double panPx = forward ? phase * SCROLL_SPEED_PX_PER_MS
                : (2 * half - phase) * SCROLL_SPEED_PX_PER_MS;
        panPx = Math.min(overflow, Math.max(0.0, panPx));

        context.enableScissor(viewX, y, viewX + viewW, y + tr.fontHeight);
        try {
            context.drawText(tr, Text.literal(text),
                    viewX - (int) Math.round(panPx), y, 0xFFFFFFFF, false);
        } finally {
            context.disableScissor();
        }
    }

    // 手动实现边框绘制
    private void drawBorder(DrawContext context, int x, int y, int width, int height, int color) {
        // 上边框
        context.fill(x, y, x + width, y + 1, color);
        // 下边框
        context.fill(x, y + height - 1, x + width, y + height, color);
        // 左边框
        context.fill(x, y + 1, x + 1, y + height - 1, color);
        // 右边框
        context.fill(x + width - 1, y + 1, x + width, y + height - 1, color);
    }

    // 从鼠标位置更新滚动
    private void updateScrollFromMouse(double mouseY, int scrollBarY, int scrollBarHeight) {
        float progress = (float)(mouseY - scrollBarY) / scrollBarHeight;
        progress = MathHelper.clamp(progress, 0.0f, 1.0f);
        this.scrollProgress = progress;
        this.scrollOffset = (int)(progress * Math.max(0, options.size() - maxVisibleOptions));
    }

    // 更新滚动进度
    private void updateScrollProgress() {
        int maxScroll = Math.max(0, options.size() - maxVisibleOptions);
        if (maxScroll == 0) {
            this.scrollProgress = 0.0f;
        } else {
            this.scrollProgress = (float)scrollOffset / maxScroll;
        }
    }

    // 空实现（移除错误的@Override注解）
    public void onClick(double mouseX, double mouseY) {}

    @Override
    public void setFocused(boolean focused) {}

    @Override
    public boolean isFocused() {
        return false;
    }
}

