package com.example.darksoulsstylepatch.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 预设操作确认界面（覆盖预设时的待确认，mojang API 版本）。
 */
public class PresetConfirmScreen extends Screen {

    private final Component message;
    private final Runnable onConfirm;
    private final Screen backScreen;

    public PresetConfirmScreen(Component title, Component message, Runnable onConfirm, Screen backScreen) {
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

        this.addRenderableWidget(Button.builder(
                Component.translatable("better-biome-display.preset.naming.confirm"), b -> {
                    if (onConfirm != null) {
                        onConfirm.run();
                    }
                }).bounds(centerX - 101, centerY + 28, 100, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.translatable("better-biome-display.preset.naming.cancel"), b -> cancel())
                .bounds(centerX + 1, centerY + 28, 100, 20).build());
    }

    private void cancel() {
        if (backScreen != null) {
            net.minecraft.client.Minecraft.getInstance().setScreen(backScreen);
        } else {
            onClose();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 30, 0xFFFFFFFF);
        if (message != null) {
            int y = this.height / 2 - 6;
            String[] lines = message.getString().split("\n");
            for (String line : lines) {
                graphics.drawCenteredString(this.font, Component.literal(line), this.width / 2, y, 0xFFFFFFFF);
                y += this.font.lineHeight;
            }
        }
    }
    @Override
    public void removed() {
        super.removed();
        HudRenderer.isInSettingsScreen = false;
    }
}
