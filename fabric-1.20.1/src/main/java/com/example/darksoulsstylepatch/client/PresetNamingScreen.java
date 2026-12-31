package com.example.darksoulsstylepatch.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.function.Consumer;

/**
 * 预设命名/重命名界面（参考领域版命名界面）。
 * 用于"保存预设"（输入新预设名）与"重命名预设"（修改预设名与文件名）。
 * 确认时把通过校验的名称回传给调用方，由调用方执行保存/重命名并刷新来源界面。
 */
public class PresetNamingScreen extends Screen {

    private static final int MAX_NAME_LENGTH = 40;
    private static final String INVALID_FILE_CHARS = "\\/:*?\"<>|";

    private final String initialName;
    private final Consumer<String> onConfirm;
    private final Screen backScreen;
    private TextFieldWidget nameField;
    private String errorMessage = "";

    public PresetNamingScreen(Text title, String initialName, Consumer<String> onConfirm, Screen backScreen) {
        super(title);
        this.initialName = initialName == null ? "" : initialName;
        this.onConfirm = onConfirm;
        this.backScreen = backScreen;
    }

    @Override
    protected void init() {
        HudRenderer.isInSettingsScreen = true;
        int centerX = this.width / 2;
        int centerY = this.height / 2;

        this.nameField = new TextFieldWidget(this.textRenderer, centerX - 100, centerY - 20, 200, 20,
                Text.translatable("better-biome-display.preset.name_field"));
        this.nameField.setMaxLength(MAX_NAME_LENGTH);
        this.nameField.setText(initialName);
        // 全选已有内容，方便直接输入替换
        this.nameField.setSelectionStart(0);
        this.nameField.setSelectionEnd(initialName.length());
        this.addDrawableChild(this.nameField);
        this.setInitialFocus(this.nameField);

        this.addDrawableChild(ButtonWidget.builder(
                Text.translatable("better-biome-display.preset.naming.confirm"), b -> confirm())
                .dimensions(centerX - 101, centerY + 18, 100, 20).build());
        this.addDrawableChild(ButtonWidget.builder(
                Text.translatable("better-biome-display.preset.naming.cancel"), b -> cancel())
                .dimensions(centerX + 1, centerY + 18, 100, 20).build());
    }

    private void confirm() {
        String name = nameField.getText().trim();
        if (name.isEmpty()) {
            errorMessage = Text.translatable("better-biome-display.preset.name_empty").getString();
            return;
        }
        if (hasInvalidChars(name)) {
            errorMessage = Text.translatable("better-biome-display.preset.name_invalid").getString();
            return;
        }
        if (onConfirm != null) {
            onConfirm.accept(name);
        }
    }

    private void cancel() {
        if (backScreen != null) {
            net.minecraft.client.MinecraftClient.getInstance().setScreen(backScreen);
        } else {
            close();
        }
    }

    private static boolean hasInvalidChars(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isISOControl(c)) return true;
            if (INVALID_FILE_CHARS.indexOf(c) >= 0) return true;
        }
        return false;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        // 不要手动调用 renderBackground()，super.render() 内部会渲染并模糊一次背景
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, this.height / 2 - 45, 0xFFFFFFFF);
        super.render(context, mouseX, mouseY, delta);
        if (!errorMessage.isEmpty()) {
            context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(errorMessage),
                    this.width / 2, this.height / 2 + 48, 0xFFFF5555);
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
