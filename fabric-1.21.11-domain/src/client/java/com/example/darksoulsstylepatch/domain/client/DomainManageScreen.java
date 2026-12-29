package com.example.darksoulsstylepatch.domain.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/**
 * 领域管理之书"无领域"提示界面（纯提示，无任何领域检测/列表）。
 *
 * 仅在玩家没有任何可管理领域（自己创建或有权限）时被 DomainTome 打开：
 * - 只显示"还没有领域"提示文本
 * - 只提供关闭按钮
 * 不检测、不列出任何领域。
 */
public class DomainManageScreen extends Screen {

    public DomainManageScreen() {
        super(Text.translatable("domain.tome.title"));
    }

    @Override
    protected void init() {
        // 关闭按钮（右下角）
        addDrawableChild(ButtonWidget.builder(Text.translatable("domain.button.close"),
                b -> this.close()).dimensions(this.width - 70, this.height - 30, 60, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawTextWithShadow(this.textRenderer, this.title, this.width / 2 - this.textRenderer.getWidth(this.title) / 2, 8, 0xFFFFFFFF);
        // 提示文本（居中，多行）
        Text empty = Text.translatable("domain.tome.empty");
        context.drawCenteredTextWithShadow(this.textRenderer, empty, this.width / 2, this.height / 2 - 10, 0xFFAAAAAA);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
