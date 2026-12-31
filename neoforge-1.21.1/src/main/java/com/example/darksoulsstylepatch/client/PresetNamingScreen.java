package com.example.darksoulsstylepatch.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * 预设命名/重命名界面（参考领域版命名界面，mojang API 版本）。
 * 用于"保存预设"（输入新预设名）与"重命名预设"（修改预设名与文件名）。
 */
public class PresetNamingScreen extends Screen {

    private static final int MAX_NAME_LENGTH = 40;
    private static final String INVALID_FILE_CHARS = "\\/:*?\"<>|";

    private final String initialName;
    private final Consumer<String> onConfirm;
    private final Screen backScreen;
    private EditBox nameField;
    private String errorMessage = "";

    public PresetNamingScreen(Component title, String initialName, Consumer<String> onConfirm, Screen backScreen) {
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

        this.nameField = new EditBox(this.font, centerX - 100, centerY - 20, 200, 20,
                Component.translatable("better-biome-display.preset.name_field"));
        this.nameField.setMaxLength(MAX_NAME_LENGTH);
        this.nameField.setValue(initialName);
        // 打开即全选默认名，玩家直接输入即可覆盖
        this.nameField.setCursorPosition(initialName.length());
        this.nameField.setHighlightPos(0);
        this.addRenderableWidget(this.nameField);

        this.addRenderableWidget(Button.builder(
                Component.translatable("better-biome-display.preset.naming.confirm"), b -> confirm())
                .bounds(centerX - 101, centerY + 18, 100, 20).build());
        this.addRenderableWidget(Button.builder(
                Component.translatable("better-biome-display.preset.naming.cancel"), b -> cancel())
                .bounds(centerX + 1, centerY + 18, 100, 20).build());
    }

    private void confirm() {
        String name = nameField.getValue().trim();
        if (name.isEmpty()) {
            errorMessage = Component.translatable("better-biome-display.preset.name_empty").getString();
            return;
        }
        if (hasInvalidChars(name)) {
            errorMessage = Component.translatable("better-biome-display.preset.name_invalid").getString();
            return;
        }
        if (onConfirm != null) {
            onConfirm.accept(name);
        }
    }

    private void cancel() {
        if (backScreen != null) {
            net.minecraft.client.Minecraft.getInstance().setScreen(backScreen);
        } else {
            onClose();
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
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // super.render 内部会绘制背景，无需手动绘制背景
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 45, 0xFFFFFFFF);
        if (!errorMessage.isEmpty()) {
            graphics.drawCenteredString(this.font, Component.literal(errorMessage),
                    this.width / 2, this.height / 2 + 48, 0xFFFF5555);
        }
    }
    @Override
    public void removed() {
        super.removed();
        HudRenderer.isInSettingsScreen = false;
    }
}
