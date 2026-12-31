package com.example.darksoulsstylepatch.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.List;

/**
 * 预设操作确认界面（覆盖预设时的待确认，参考领域版删除确认界面）。
 * 中间显示消息，下方左"确认"、右"取消"，取消返回来源界面。
 * 消息按 \n 自动多行渲染，避免显示为方块 LF 字符。
 */
public class PresetConfirmScreen extends Screen {

    private final Text message;
    private final Runnable onConfirm;
    private final Screen backScreen;

    public PresetConfirmScreen(Text title, Text message, Runnable onConfirm, Screen backScreen) {
        super(title);
        this.message = message;
        this.onConfirm = onConfirm;
        this.backScreen = backScreen;
    }

    @Override
    protected void init() {
        HudRenderer.isInSettingsScreen = true;
        int centerX = this.width / 2;
        int centerY = this.height / 2;

        this.addDrawableChild(ButtonWidget.builder(
                Text.translatable("better-biome-display.preset.naming.confirm"), b -> {
                    if (onConfirm != null) {
                        onConfirm.run();
                    }
                }).dimensions(centerX - 101, centerY + 28, 100, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.translatable("better-biome-display.preset.naming.cancel"), b -> cancel())
                .dimensions(centerX + 1, centerY + 28, 100, 20).build());
    }

    private void cancel() {
        if (backScreen != null) {
            net.minecraft.client.MinecraftClient.getInstance().setScreen(backScreen);
        } else {
            close();
        }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        // 不要手动调用 renderBackground()，super.render() 内部会渲染并模糊一次背景
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, this.height / 2 - 30, 0xFFFFFFFF);
        super.render(context, mouseX, mouseY, delta);
        if (message != null) {
            // 按 \n 切行渲染，避免单行 drawCenteredTextWithShadow 把 \n 显示为方块 LF 字符
            String raw = message.getString();
            String[] lines = raw.split("\n");
            int lineHeight = textRenderer.fontHeight + 2;
            int totalHeight = lines.length * lineHeight;
            int startY = this.height / 2 - totalHeight / 2 + lineHeight / 2;
            for (int i = 0; i < lines.length; i++) {
                context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(lines[i]),
                        this.width / 2, startY + i * lineHeight, 0xFFFFFFFF);
            }
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
    @Override
    public void removed() {
        super.removed();
        HudRenderer.isInSettingsScreen = false;
    }
}
