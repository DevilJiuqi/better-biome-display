package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Matrix3x2f;
import java.util.ArrayList;
import java.util.List;

public class EmptySettingsScreen extends Screen {
    // 控件列表
    private final List<GuiEventListener> allWidgets = new ArrayList<>();

    // 标题文字（显示"未实现"提示）
    private final String titleText;

    // ========== 控件尺寸常量 ==========
    private static final int WIDGET_WIDTH = 68;
    private static final int WIDGET_HEIGHT = 14;
    private static final int SPACING = 2;

    // 屏幕坐标
    private int screenCenterX;
    private int screenCenterY;

    // 固定名称
    private Component fixedBiomeName = Component.literal("未知群系");
    private Component fixedDimensionName = Component.literal("未知维度");

    // 1.21.11 中 GuiGraphics.pose() 返回 Matrix3x2fStack，没有 pushPose/popPose。
    // 用临时矩阵保存/恢复渲染矩阵。嵌套时用各自的临时矩阵。
    private static final Matrix3x2f tempMatrix = new Matrix3x2f();
    private static final Matrix3x2f shadowMatrix = new Matrix3x2f();
    private static final Matrix3x2f softShadowMatrix = new Matrix3x2f();

    public EmptySettingsScreen(String title) {
        super(Component.literal(title));
        this.titleText = title;
        fixedBiomeName = getCurrentBiomeText();
        fixedDimensionName = getCurrentDimensionText();
        HudRenderer.isInSettingsScreen = true;
    }

    @Override
    public void renderBackground(GuiGraphics context, int mouseX, int mouseY, float partialTick) {
        // 空实现，全透明
    }

    @Override
    protected void init() {
        // 设置界面/切换模块时保持隐藏标记：旧界面 removed() 会清 false，新界面 init() 必须重新置 true
        HudRenderer.isInSettingsScreen = true;
        super.init();
        screenCenterX = this.width / 2;
        screenCenterY = this.height / 2;
        allWidgets.clear();

        // 1. 顶部模块按钮
        addModuleButtons(20, 10);
    }

    // ========== 顶部模块按钮 ==========
    private void addModuleButtons(int startX, int y) {
        Button fontBtn = Button.builder(Component.literal("字体"), b -> switchGlobalModule(ModConfig.ModuleEditor.BIOME))
                .bounds(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(fontBtn);
        allWidgets.add(fontBtn);

        Button backgroundBtn = Button.builder(Component.literal("背景"), b -> switchGlobalModule(ModConfig.ModuleEditor.BACKGROUND))
                .bounds(startX + WIDGET_WIDTH + SPACING, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(backgroundBtn);
        allWidgets.add(backgroundBtn);

        Button soundBtn = Button.builder(Component.literal("音效"), b -> switchGlobalModule(ModConfig.ModuleEditor.SOUND))
                .bounds(startX + (WIDGET_WIDTH + SPACING)*2, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addRenderableWidget(soundBtn);
        allWidgets.add(soundBtn);

        for (GuiEventListener e : children()) {
            if (e instanceof Button btn) {
                String text = btn.getMessage().getString();
                if ((ModConfig.currentGlobalModule == ModConfig.ModuleEditor.BIOME && text.equals("字体")) ||
                        (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.BACKGROUND && text.equals("背景")) ||
                        (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.SOUND && text.equals("音效"))) {
                    btn.active = false;
                    break;
                }
            }
        }
    }

    // ========== 模块切换方法 ==========
    private static void switchGlobalModule(ModConfig.ModuleEditor newModule) {
        ModConfig.currentGlobalModule = newModule;
        switch (newModule) {
            case BACKGROUND:
                Minecraft.getInstance().setScreen(new BackgroundSettingsScreen());
                break;
            case SOUND:
                Minecraft.getInstance().setScreen(new SoundSettingsScreen());
                break;
            case BIOME:
                Minecraft.getInstance().setScreen(new BiomeSettingsScreen());
                break;
        }
    }

    // ========== 渲染方法 ==========
    @Override
    public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        // 先渲染预览HUD（在最底层）
        renderAllModulePreviews(context);

        // 再渲染界面控件
        super.render(context, mouseX, mouseY, delta);

        // 渲染"未实现"提示文字（在中间）
        int textWidth = font.width(titleText);
        context.drawString(font, titleText,
                (this.width - textWidth) / 2, this.height / 2,
                0xFFFFFFFF, false);
    }

    // ========== 渲染所有模块的预览（背景→维度→群系） ==========
    private void renderAllModulePreviews(GuiGraphics context) {
        int screenCenterX = this.width / 2;
        int screenCenterY = this.height / 2;

        // 第一层：背景（空占位，以后再做）
        // 暂时什么都不画，留位置

        // 第二层：维度预览
        renderModulePreview(context, screenCenterX, screenCenterY,
                ModConfig.dimensionDisplayConfig,
                fixedDimensionName);

        // 第三层：群系预览（最上层）
        renderModulePreview(context, screenCenterX, screenCenterY,
                ModConfig.biomeDisplayConfig,
                fixedBiomeName);
    }

    private void renderModulePreview(GuiGraphics context, int screenCenterX, int screenCenterY,
                                     Object configObj, Component displayText) {
        int baseX, baseY, fontSize;
        boolean shadowEnabled, softShadowEnabled;
        int shadowX, shadowY;
        ModConfig.Stage stage;
        String selectedFont;
        int fontResolution;

        if (configObj instanceof ModConfig.BiomeDisplayConfig) {
            ModConfig.BiomeDisplayConfig config = (ModConfig.BiomeDisplayConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            fontSize = config.fontSize;
            shadowEnabled = config.shadowEnabled;
            softShadowEnabled = config.softShadowEnabled;
            shadowX = config.shadowX;
            shadowY = config.shadowY;
            stage = getStageFromConfig(config);
            selectedFont = config.selectedFont;
            fontResolution = config.fontResolution;
        } else {
            ModConfig.DimensionDisplayConfig config = (ModConfig.DimensionDisplayConfig) configObj;
            baseX = config.baseX;
            baseY = config.baseY;
            fontSize = config.fontSize;
            shadowEnabled = config.shadowEnabled;
            softShadowEnabled = config.softShadowEnabled;
            shadowX = config.shadowX;
            shadowY = config.shadowY;
            stage = getStageFromConfig(config);
            selectedFont = config.selectedFont;
            fontResolution = config.fontResolution;
        }

        // 计算不透明度
        float alpha = stage.opacity / 100.0f;
        if (alpha <= 0) return;

        // 渲染位置
        int renderX = screenCenterX + baseX + stage.x;
        int renderY = screenCenterY + baseY + stage.y;

        // 计算颜色
        int alphaInt = Math.max(0, Math.min(255, (int)(alpha * 255)));
        int colorR = Math.max(0, Math.min(255, stage.r));
        int colorG = Math.max(0, Math.min(255, stage.g));
        int colorB = Math.max(0, Math.min(255, stage.b));
        int textColor = (alphaInt << 24) | (colorR << 16) | (colorG << 8) | colorB;

        // 字号缩放
        float fontSizeScale = Math.max(0.01f, fontSize / 100.0f);

        // 统一应用缩放和位移
        tempMatrix.set(context.pose());
        context.pose().translate(renderX, renderY);
        context.pose().scale(fontSizeScale, fontSizeScale);
        context.pose().translate(-renderX, -renderY);

        // 柔和阴影（嵌套矩阵，用独立的 softShadowMatrix）
        if (shadowEnabled && alphaInt > 0) {
            if (softShadowEnabled) {
                int softShadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.25f)));
                int softShadowColor = (softShadowAlphaInt << 24) | 0x000000;
                softShadowMatrix.set(context.pose());
                float softShadowOffsetX = (float) (shadowX + 1) / fontSizeScale / 2.0f;
                float softShadowOffsetY = (float) (shadowY + 1) / fontSizeScale / 2.0f;
                context.pose().translate(softShadowOffsetX, softShadowOffsetY);
                drawPreviewText(context, displayText, renderX, renderY, softShadowColor, selectedFont, fontResolution);
                context.pose().set(softShadowMatrix);
            }

            // 普通阴影（嵌套矩阵，用独立的 shadowMatrix）
            int shadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            shadowMatrix.set(context.pose());
            float shadowOffsetX = (float) shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float) shadowY / fontSizeScale / 2.0f;
            context.pose().translate(shadowOffsetX, shadowOffsetY);
            drawPreviewText(context, displayText, renderX, renderY, shadowColor, selectedFont, fontResolution);
            context.pose().set(shadowMatrix);
        }

        // 主文字
        drawPreviewText(context, displayText, renderX, renderY, textColor, selectedFont, fontResolution);

        // 恢复矩阵
        context.pose().set(tempMatrix);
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
        } else {
            ModConfig.DimensionDisplayConfig config = (ModConfig.DimensionDisplayConfig) configObj;
            switch (ModConfig.currentGlobalStage) {
                case FADEIN: return config.fadeInStage;
                case STAY: return config.stayStage;
                case FADEOUT: return config.fadeOutStage;
            }
            return config.stayStage;
        }
    }

    private void drawPreviewText(GuiGraphics context, Component text, int x, int y, int color) {
        drawPreviewText(context, text, x, y, color, "默认", 2);
    }

    private void drawPreviewText(GuiGraphics context, Component text, int x, int y, int color,
                                 String selectedFont, int fontResolution) {
        String textStr = text.getString();
        boolean useCustomFont = !"默认".equals(selectedFont);
        if (useCustomFont) {
            HudRenderer.ensureFontLoaded(selectedFont, fontResolution);
            float extraScale = 1.0f;
            float textWidth = HudRenderer.getCustomFontStringWidth(textStr, extraScale);
            float centeredX = x - textWidth / 2;
            HudRenderer.drawCustomFontString(context, textStr, centeredX, y, color, extraScale);
        } else {
            int textWidth = font.width(text);
            int centeredX = x - textWidth / 2;
            // 1.21.11 的 drawString 直接用 ARGB color 参数（含 alpha），无需 setShaderColor
            context.drawString(font, text, centeredX, y, color, false);
        }
    }

    // 获取当前群系名称
    private Component getCurrentBiomeText() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return Component.literal("未知群系");
        }
        BlockPos pos = mc.player.blockPosition();
        var biomeEntry = mc.level.getBiome(pos);
        var biomeKey = biomeEntry.unwrapKey().orElse(null);
        if (biomeKey == null) {
            return Component.literal("未知群系");
        }
        Identifier biomeId = biomeKey.identifier();
        return Component.translatable("biome." + biomeId.getNamespace() + "." + biomeId.getPath());
    }

    // 获取当前维度名称
    private Component getCurrentDimensionText() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return Component.literal("未知维度");
        }
        var dimensionKey = mc.level.dimension();
        Identifier dimensionId = dimensionKey.identifier();
        return Component.translatable("dimension." + dimensionId.getNamespace() + "." + dimensionId.getPath());
    }

    @Override
    public void onClose() {
        super.onClose();
        HudRenderer.isInSettingsScreen = false;
    }
}

