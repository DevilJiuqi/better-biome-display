package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.DomainBox;
import com.example.darksoulsstylepatch.domain.item.DomainItems;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

/**
 * 领域选区 HUD 文字提示（仅文字，不做任何屏幕投影绘制）。
 *
 * 世界里的 3D 选区预览由 {@link DomainSelectionWorldRenderer} 渲染。
 * 本类只负责屏幕 HUD 的状态说明文字（模式 / 角点状态 / 待确认 / 操作提示）。
 */
public class DomainSelectionRenderer {

    private DomainSelectionRenderer() {}

    public static void register() {
        HudRenderCallback.EVENT.register((context, tickCounter) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player == null || mc.world == null) return;
            if (mc.player.getMainHandStack().getItem() != DomainItems.DOMAIN_WAND) return;
            renderText(context, mc, DomainInputHandler.getSelection());
        });
    }

    private static void renderText(DrawContext context, MinecraftClient mc, DomainSelection sel) {
        TextRenderer tr = mc.textRenderer;
        int sw = context.getScaledWindowWidth();
        int sh = context.getScaledWindowHeight();
        int x = sw / 2 + 8;
        int y = sh / 2 - 8;

        // 模式行
        int modeColor = sel.getMode().previewColor;
        String modeText;
        if (sel.isEditingMode()) {
            modeText = "修改领域 | 模式: " + sel.getMode().displayName;
        } else {
            modeText = "模式: " + sel.getMode().displayName;
        }
        context.drawText(tr, Text.literal(modeText), x, y, modeColor, true);
        y += 12;

        // 待确认态提示
        if (sel.isPending()) {
            if (sel.isPendingConfirm()) {
                context.drawText(tr, Text.literal("再按 Shift+左键 确认 / 左键取消"), x, y, 0xFF55FFFF, true);
            } else {
                context.drawText(tr, Text.literal("再按 Shift+右键 撤销 / 左键取消"), x, y, 0xFF55FFFF, true);
            }
            return; // 待确认时不显示其他状态行
        }

        // 普通状态行：角点进度 + 操作提示
        if (sel.getMode() == DomainSelection.Mode.NEW && sel.isEditingMode() && !sel.getAccumulated().isEmpty()) {
            context.drawText(tr, Text.literal("需先 Shift+双击右键 清空该领域选区才能选角"), x, y, 0xFFFFAA00, true);
            y += 12;
        } else if (sel.hasCorner2()) {
            String info = "角1(" + sel.getCorner1X() + "," + sel.getCorner1Y() + "," + sel.getCorner1Z()
                    + ") 角2(" + sel.getCorner2X() + "," + sel.getCorner2Y() + "," + sel.getCorner2Z() + ")";
            context.drawText(tr, Text.literal(info), x, y, 0xFFFFFFFF, true);
            y += 12;
            context.drawText(tr, Text.literal("Shift+左键 确认此区域"), x, y, 0xFFFFFFFF, true);
        } else if (sel.hasCorner1()) {
            String info = "角1(" + sel.getCorner1X() + "," + sel.getCorner1Y() + "," + sel.getCorner1Z() + ") 点击设定角2";
            context.drawText(tr, Text.literal(info), x, y, 0xFFFFFFFF, true);
        } else {
            if (sel.getMode() == DomainSelection.Mode.NEW) {
                // 新选区模式：首次左键清空重来 / 创建
                if (sel.getAccumulated().isEmpty()) {
                    context.drawText(tr, Text.literal("左键选择第一个角点"), x, y, 0xFFFFFFFF, true);
                } else {
                    context.drawText(tr, Text.literal("左键=取消前面操作重新选角1 | Shift+双击左键=创建"), x, y, 0xFFFFFFFF, true);
                }
            } else {
                // ADD/SUBTRACT：连续绘制
                context.drawText(tr, Text.literal("左键选择角点 | Shift+双击左键=确认 | Shift+双击右键=撤销本区域"), x, y, 0xFFFFFFFF, true);
            }
        }

        // 累积选区数量
        if (!sel.getAccumulated().isEmpty()) {
            y += 12;
            int count = sel.getAccumulated().size();
            String acc = "已确认区域: " + count + " 个";
            if (sel.isEditingMode()) {
                acc = "修改领域 | 已确认区域: " + count + " 个";
            }
            context.drawText(tr, Text.literal(acc), x, y, 0xFF00FFFF, true);
            y += 12;
            if (sel.getMode() == DomainSelection.Mode.NEW) {
                context.drawText(tr, Text.literal("Shift+双击左键=创建/保存 | Shift+双击右键=撤销全部"), x, y, 0xFF00FFFF, true);
            }
        }

        // 模式切换提示（一行）
        y += 12;
        context.drawText(tr, Text.literal("右键=切换模式(不影响已选区域)"), x, y, 0xFFAAAAAA, true);
    }
}
