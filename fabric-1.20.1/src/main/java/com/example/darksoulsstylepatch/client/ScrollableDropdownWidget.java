package com.example.darksoulsstylepatch.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.screen.narration.NarrationMessageBuilder;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;

import java.util.List;
import java.util.function.Consumer;

/**
 * 覆盖层填充：使用 getGuiOverlay() 层，该层在 TEXT 层之后渲染，
 * 因此覆盖层背景能盖住设置项的文字。
 */
class ImmediateFill {
    static void fill(DrawContext context, int x1, int y1, int x2, int y2, int color) {
        context.fill(RenderLayer.getGuiOverlay(), x1, y1, x2, y2, color);
    }

    static void drawBorder(DrawContext context, int x, int y, int width, int height, int color) {
        fill(context, x, y, x + width, y + 1, color);
        fill(context, x, y + height - 1, x + width, y + height, color);
        fill(context, x, y + 1, x + 1, y + height - 1, color);
        fill(context, x + width - 1, y + 1, x + width, y + height - 1, color);
    }
}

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
    private boolean isOpen = false; // 是否展开
    private int scrollOffset = 0; // 滚动偏移量
    private final int maxVisibleOptions = 4; // 最大可见选项数
    private boolean isDraggingScroll = false; // 是否拖动滚动条
    private float scrollProgress = 0.0f; // 滚动进度（0-1）
    
    private java.util.function.Predicate<String> hasStarMarker; // 判断选项是否有★标记的回调
    private java.util.function.Function<String, String> displayNameMapper; // 将选项值转换为显示名称的回调
    private java.util.function.Supplier<List<String>> refreshOptionsCallback; // 刷新选项列表的回调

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
    private static final double SCROLL_SPEED_PX_PER_MS = 0.015; // 15px/秒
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
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // 禁用状态下不响应点击（防止父类 active=false 但下拉仍能打开）
        if (!this.active) {
            return false;
        }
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
                    this.setMessage(Text.literal(selected));
                    this.isOpen = false;
                    return true;
                }
            }

            // 点击下拉框外的任何地方自动收起
            this.isOpen = false;
            return false;
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    // ✅ 终极修复：直接使用Click对象返回的坐标，不再进行任何转换
    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (this.isDraggingScroll && this.isOpen) {
            int scrollBarY = this.getY() + this.height;
            int scrollBarHeight = maxVisibleOptions * OPTION_HEIGHT;
            updateScrollFromMouse(mouseY, scrollBarY, scrollBarHeight);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        this.isDraggingScroll = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double verticalAmount) {
        if (this.isOpen && isMouseOver(mouseX, mouseY)) {
            // 滚轮向上滚动：向上翻页
            // 滚轮向下滚动：向下翻页
            int scrollStep = (int) Math.signum(verticalAmount);
            this.scrollOffset = MathHelper.clamp(this.scrollOffset - scrollStep, 0, Math.max(0, options.size() - maxVisibleOptions));
            updateScrollProgress();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, verticalAmount);
    }

    @Override
    public void renderButton(DrawContext context, int mouseX, int mouseY, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();

        // 绘制主按钮背景（半透明）
        context.fill(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0xCC1E1E1E);
        // 绘制按钮边框
        drawBorder(context, this.getX(), this.getY(), this.width, this.height, 0xFFFFFFFF);
        // 按钮文本（垂直居中；超长且鼠标悬停时平滑左右平移）
        String buttonText = this.getMessage().getString();
        int maxTextWidth = this.width - 20;
        boolean buttonHovered = mouseX >= this.getX() && mouseX <= this.getX() + this.width &&
                mouseY >= this.getY() && mouseY <= this.getY() + this.height;
        int textTop = this.getY() + (this.height - mc.textRenderer.fontHeight) / 2;
        if (buttonHovered && mc.textRenderer.getWidth(buttonText) > maxTextWidth) {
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
        // 且不占用/不改变文件名本身的位置（有 ★ 标记的选项都在这里显示）。
        String buttonMarker = hasStarMarker.test(this.getMessage().getString()) ? "★" : "";
        if (!buttonMarker.isEmpty()) {
            context.drawText(mc.textRenderer, Text.literal(buttonMarker),
                    this.getX() + this.width - 22,
                    this.getY() + (this.height - mc.textRenderer.fontHeight) / 2,
                    0xFFFFFFFF, false);
        }
        
        // 按钮悬浮提示（超长未完全显示时显示完整名）
        if (mouseX >= this.getX() && mouseX <= this.getX() + this.width &&
                mouseY >= this.getY() && mouseY <= this.getY() + this.height) {
            if (mc.textRenderer.getWidth(buttonText) > maxTextWidth) {
                this.showTooltip = true;
                this.hoverTooltip = buttonText;
            }
        } else {
            this.showTooltip = false;
        }
    }

    public void renderDropdownOverlay(DrawContext context, int mouseX, int mouseY, float delta) {
        if (this.isOpen) {
            // 在绘制下拉覆盖层前，把 Screen 已经写出的 GUI / TEXT 批次一次性刷到 GPU
            // 这样下拉框内部的 fill/drawText 会在之后提交，天然盖在设置项文字上面
            context.getVertexConsumers().draw();
            renderDropdownList(context, mouseX, mouseY, delta);
            // 下拉框内部文字也需要立刻提交，避免再和后面的 tooltip 背景混用
            context.getVertexConsumers().draw();
        }
    }

    private void renderDropdownList(DrawContext context, int mouseX, int mouseY, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int visibleOptions = Math.min(maxVisibleOptions, options.size());
        int dropdownHeight = visibleOptions * OPTION_HEIGHT;

        // ===== Phase 1: 绘制所有背景元素 (GUI_OVERLAY 层) =====
        ImmediateFill.fill(context, this.getX(), this.getY() + this.height,
                this.getX() + dropdownWidth, this.getY() + this.height + dropdownHeight,
                0xCC1E1E1E);
        ImmediateFill.drawBorder(context, this.getX(), this.getY() + this.height,
                dropdownWidth, dropdownHeight, 0xFFFFFFFF);

        // 收集悬浮状态（为 Phase 1 的高亮和 Phase 2 的文字做准备）
        int[] hoveredIndex = new int[1];
        hoveredIndex[0] = -1;
        for (int i = 0; i < visibleOptions; i++) {
            int optionIndex = i + scrollOffset;
            if (optionIndex >= options.size()) break;
            int optionY = this.getY() + this.height + OPTION_HEIGHT * i;
            if (mouseX >= this.getX() && mouseX <= this.getX() + dropdownWidth - SCROLL_BAR_WIDTH &&
                    mouseY >= optionY && mouseY <= optionY + OPTION_HEIGHT) {
                hoveredIndex[0] = i;
                break;
            }
        }

        // Phase 1a: 绘制所有高亮行
        for (int i = 0; i < visibleOptions; i++) {
            int optionIndex = i + scrollOffset;
            if (optionIndex >= options.size()) break;
            int optionY = this.getY() + this.height + OPTION_HEIGHT * i;
            if (i == hoveredIndex[0]) {
                ImmediateFill.fill(context, this.getX(), optionY,
                        this.getX() + dropdownWidth - SCROLL_BAR_WIDTH, optionY + OPTION_HEIGHT,
                        0xFF404040);
            }
        }

        // Phase 1b: 绘制滚动条
        if (options.size() > maxVisibleOptions) {
            int scrollBarX = this.getX() + dropdownWidth - SCROLL_BAR_WIDTH;
            int scrollBarY = this.getY() + this.height;
            int scrollBarHeight = maxVisibleOptions * OPTION_HEIGHT;
            ImmediateFill.fill(context, scrollBarX, scrollBarY,
                    scrollBarX + SCROLL_BAR_WIDTH, scrollBarY + scrollBarHeight,
                    0xFF333333);
            int sliderHeight = Math.max(10, (int)(scrollBarHeight * ((float)maxVisibleOptions / options.size())));
            int sliderY = scrollBarY + (int)(scrollProgress * (scrollBarHeight - sliderHeight));
            int sliderColor;
            if (this.isDraggingScroll ||
                    (mouseX >= scrollBarX && mouseX <= scrollBarX + SCROLL_BAR_WIDTH &&
                            mouseY >= scrollBarY && mouseY <= scrollBarY + scrollBarHeight)) {
                sliderColor = 0xFF888888;
            } else {
                sliderColor = 0xFF666666;
            }
            ImmediateFill.fill(context, scrollBarX + 1, sliderY,
                    scrollBarX + SCROLL_BAR_WIDTH - 1, sliderY + sliderHeight,
                    sliderColor);
        }

        // ===== Phase 2: 把背景元素提交到屏幕，然后清除 depth buffer =====
        // flush 后 depth buffer 中仍有设置项的深度值
        // 用 glClear 清除后，即使 drawText 内部启用深度测试，也不会有旧值阻挡新内容
        context.getVertexConsumers().draw();
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);

        // ===== Phase 3: 绘制所有文字元素 (TEXT 层) =====
        for (int i = 0; i < visibleOptions; i++) {
            int optionIndex = i + scrollOffset;
            if (optionIndex >= options.size()) break;

            String option = options.get(optionIndex);
            int optionY = this.getY() + this.height + OPTION_HEIGHT * i;

            // 选项文本：超长且鼠标悬停该行时平滑左右平移，否则截断
            String displayName = displayNameMapper.apply(option);
            int optionMaxWidth = dropdownWidth - SCROLL_BAR_WIDTH - 20;
            boolean optionHovered = i == hoveredIndex[0];
            int optionTextTop = optionY + (OPTION_HEIGHT - mc.textRenderer.fontHeight) / 2;
            if (optionHovered && mc.textRenderer.getWidth(displayName) > optionMaxWidth) {
                drawHoverScrollText(context, mc.textRenderer, displayName,
                        this.getX() + 4, optionTextTop, optionMaxWidth, HOVER_KEY_ROW_BASE + optionIndex);
            } else {
                String displayedOption = mc.textRenderer.trimToWidth(displayName, optionMaxWidth);
                if (!displayedOption.equals(displayName)) {
                    displayedOption = mc.textRenderer.trimToWidth(displayName, optionMaxWidth - mc.textRenderer.getWidth("...")) + "...";
                }
                context.drawText(mc.textRenderer, Text.literal(displayedOption),
                        this.getX() + 4, optionTextTop, 0xFFFFFFFF, false);
            }

            // ★标记
            if (hasStarMarker.test(option)) {
                int starX = this.getX() + dropdownWidth - SCROLL_BAR_WIDTH - 16;
                context.drawText(mc.textRenderer, Text.literal("★"),
                        starX, optionY + (OPTION_HEIGHT - mc.textRenderer.fontHeight) / 2,
                        0xFFFFFFFF, false);
            }

            // 选项悬浮提示（超长未完全显示时显示完整名）
            if (i == hoveredIndex[0] && mc.textRenderer.getWidth(displayName) > optionMaxWidth) {
                this.showTooltip = true;
                this.hoverTooltip = displayName;
            }
        }

        // ===== Phase 4: 提交文字 =====
        context.getVertexConsumers().draw();

        // 如果没有选项悬停，关闭提示
        if (hoveredIndex[0] < 0 && !isMouseOverButton(mouseX, mouseY)) {
            this.showTooltip = false;
        }
    }

    private boolean isMouseOverButton(double mouseX, double mouseY) {
        return mouseX >= this.getX() && mouseX <= this.getX() + this.width &&
                mouseY >= this.getY() && mouseY <= this.getY() + this.height;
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

        // 关键：绘制 tooltip 前把下层（设置项）文字刷到屏幕，这样 tooltip 背景就能盖住
        context.getVertexConsumers().draw();
        
        // 绘制背景和边框 (GUI_OVERLAY 层)
        ImmediateFill.fill(context, tooltipX - 4, tooltipY - 4,
                tooltipX + textWidth + 4, tooltipY + textHeight + 4,
                0xFF000000);
        ImmediateFill.drawBorder(context, tooltipX - 4, tooltipY - 4,
                textWidth + 8, textHeight + 8, 0xFFFFFFFF);

        // 关键：把背景提交到屏幕，然后清除 depth buffer
        context.getVertexConsumers().draw();
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);

        // 绘制文本 (TEXT 层，depth buffer 已清空，不会被旧值阻挡)
        context.drawText(mc.textRenderer, text, tooltipX, tooltipY, 0xFFFFFFFF, false);
        context.getVertexConsumers().draw();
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

