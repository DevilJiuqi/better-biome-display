package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.Domain;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import java.util.List;

/**
 * 领域删除确认界面。
 * 画面中间显示"确认是否删除"，下方左边确认、右边取消。
 */
public class DomainDeleteConfirmScreen extends Screen {

    private final Domain domain;
    private final Runnable onConfirm;

    public DomainDeleteConfirmScreen(Domain domain, Runnable onConfirm) {
        super(Text.translatable("domain.screen.delete.title"));
        this.domain = domain;
        this.onConfirm = onConfirm;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        int centerY = this.height / 2;

        // 确认按钮（左边）
        this.addDrawableChild(ButtonWidget.builder(
                Text.translatable("domain.button.confirm"), b -> {
                    // 同步删除到服务器持久化
                    if (domain != null) {
                        com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendDelete(domain.id);
                        // 立刻从本地剔除：否则下面选"下一个"时还会选中它
                        // （跳回它自己的界面 → 点确定 → 服务端找不到 id 走"新建" → 领域复活）
                        com.example.darksoulsstylepatch.domain.client.DomainManager.removeLocal(domain.id);
                    }
                    onConfirm.run();
                    // 删除后：若当前玩家还有其他可操作领域则进入第一个，否则直接关闭
                    // 多人只统计自己创建或有权限的领域；单机/房主可继续看其它所有领域
                    net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
                    java.util.UUID playerId = mc.player != null ? mc.player.getUuid() : null;
                    // 删除后跳到"**参数切换表第一个领域**"（自己创建 → ★被授权 → ☆无权限）；
                    // 以前用 getEditable().get(0)：单机下它就是存储顺序 → 会跳到别人创建的无权限领域。
                    java.util.List<com.example.darksoulsstylepatch.domain.Domain> rest =
                            com.example.darksoulsstylepatch.domain.client.DomainManager.getDisplayList(playerId);
                    if (rest.isEmpty()) {
                        rest = com.example.darksoulsstylepatch.domain.client.DomainManager.getEditable(playerId);
                    }
                    if (!rest.isEmpty()) {
                        mc.setScreen(new com.example.darksoulsstylepatch.client.BiomeSettingsScreen(rest.get(0), true));
                    } else {
                        this.close();
                    }
                }).dimensions(centerX - 110, centerY + 30, 100, 20).build());

        // 取消按钮（右边）：回退到领域设置界面（领域模式），而非直接关闭
        this.addDrawableChild(ButtonWidget.builder(
                Text.translatable("domain.button.cancel"), b ->
                    // keepSelectedDomain=true：取消删除 → 回到**原先选中的那个领域**，不是列表第一个
                    net.minecraft.client.MinecraftClient.getInstance().setScreen(
                            new com.example.darksoulsstylepatch.client.BiomeSettingsScreen(domain, true)))
                .dimensions(centerX + 10, centerY + 30, 100, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        // 注意：不要手动调用 renderBackground()，super.render() 内部会渲染并模糊一次背景。
        super.render(context, mouseX, mouseY, delta);
        String domainName = domain == null || domain.name == null ? "" : domain.name;
        Text msg = Text.translatable("domain.screen.delete.message", domainName);
        context.drawCenteredTextWithShadow(this.textRenderer, msg, this.width / 2, this.height / 2, 0xFFFFFFFF);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
