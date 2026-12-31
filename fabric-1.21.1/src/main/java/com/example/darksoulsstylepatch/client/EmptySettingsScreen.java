package com.example.darksoulsstylepatch.client;

import com.example.darksoulsstylepatch.config.ModConfig;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import java.util.ArrayList;
import java.util.List;

public class EmptySettingsScreen extends Screen {
    // 控件列表
    private final List<Element> allWidgets = new ArrayList<>();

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
    private Text fixedBiomeName = Text.translatable("better-biome-display.unknown_biome");
    private Text fixedDimensionName = Text.translatable("better-biome-display.unknown_dimension");

    public EmptySettingsScreen(String title) {
        super(Text.literal(title));
        this.titleText = title;
        fixedBiomeName = getCurrentBiomeText();
        fixedDimensionName = getCurrentDimensionText();
        HudRenderer.isInSettingsScreen = true;
    }

    // ========== 完全透明背景 ==========
    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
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
        ButtonWidget fontBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.biome"), b -> switchGlobalModule(ModConfig.ModuleEditor.BIOME))
                .dimensions(startX, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(fontBtn);
        allWidgets.add(fontBtn);

        ButtonWidget backgroundBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.background"), b -> switchGlobalModule(ModConfig.ModuleEditor.BACKGROUND))
                .dimensions(startX + WIDGET_WIDTH + SPACING, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(backgroundBtn);
        allWidgets.add(backgroundBtn);

        ButtonWidget soundBtn = ButtonWidget.builder(Text.translatable("better-biome-display.module.sound"), b -> switchGlobalModule(ModConfig.ModuleEditor.SOUND))
                .dimensions(startX + (WIDGET_WIDTH + SPACING)*2, y, WIDGET_WIDTH, WIDGET_HEIGHT).build();
        addDrawableChild(soundBtn);
        allWidgets.add(soundBtn);

        // 根据当前模块判断高亮，不依赖按钮文字（避免国际化后文字比较失效）
        for (Element e : children()) {
            if (e instanceof ButtonWidget btn) {
                if (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.BIOME && btn == fontBtn) {
                    btn.active = false;
                } else if (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.BACKGROUND && btn == backgroundBtn) {
                    btn.active = false;
                } else if (ModConfig.currentGlobalModule == ModConfig.ModuleEditor.SOUND && btn == soundBtn) {
                    btn.active = false;
                }
            }
        }
    }

    // ========== 模块切换方法 ==========
    private static void switchGlobalModule(ModConfig.ModuleEditor newModule) {
        ModConfig.currentGlobalModule = newModule;
        switch (newModule) {
            case BACKGROUND:
                MinecraftClient.getInstance().setScreen(new BackgroundSettingsScreen());
                break;
            case SOUND:
                MinecraftClient.getInstance().setScreen(new SoundSettingsScreen());
                break;
            case BIOME:
                MinecraftClient.getInstance().setScreen(new BiomeSettingsScreen());
                break;
        }
    }

    // ========== 渲染方法 ==========
    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        // 先渲染预览HUD（在最底层）
        renderAllModulePreviews(context);

        // 再渲染界面控件
        super.render(context, mouseX, mouseY, delta);

        // 渲染"未实现"提示文字（在中间）
        int textWidth = textRenderer.getWidth(titleText);
        context.drawText(textRenderer, titleText,
                (this.width - textWidth) / 2, this.height / 2,
                0xFFFFFFFF, false);
    }

    // ========== 渲染所有模块的预览（背景→维度→群系） ==========
    private void renderAllModulePreviews(DrawContext context) {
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

    private void renderModulePreview(DrawContext context, int screenCenterX, int screenCenterY,
                                     Object configObj, Text displayText) {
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
        context.getMatrices().push();
        context.getMatrices().translate(renderX, renderY, 0);
        context.getMatrices().scale(fontSizeScale, fontSizeScale, 1);
        context.getMatrices().translate(-renderX, -renderY, 0);

        // 柔和阴影
        if (shadowEnabled && alphaInt > 0) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();

            if (softShadowEnabled) {
                int softShadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.25f)));
                int softShadowColor = (softShadowAlphaInt << 24) | 0x000000;
                context.getMatrices().push();
                float softShadowOffsetX = (float) (shadowX + 1) / fontSizeScale / 2.0f;
                float softShadowOffsetY = (float) (shadowY + 1) / fontSizeScale / 2.0f;
                context.getMatrices().translate(softShadowOffsetX, softShadowOffsetY, 0);
                drawPreviewText(context, displayText, renderX, renderY, softShadowColor, selectedFont, fontResolution);
                context.getMatrices().pop();
                context.getVertexConsumers().draw();
            }

            // 普通阴影
            int shadowAlphaInt = Math.max(1, Math.min(255, Math.round(alphaInt * 0.5f)));
            int shadowColor = (shadowAlphaInt << 24) | 0x000000;
            context.getMatrices().push();
            float shadowOffsetX = (float) shadowX / fontSizeScale / 2.0f;
            float shadowOffsetY = (float) shadowY / fontSizeScale / 2.0f;
            context.getMatrices().translate(shadowOffsetX, shadowOffsetY, 0);
            drawPreviewText(context, displayText, renderX, renderY, shadowColor, selectedFont, fontResolution);
            context.getMatrices().pop();
            context.getVertexConsumers().draw();
        }

        // 主文字
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        drawPreviewText(context, displayText, renderX, renderY, textColor, selectedFont, fontResolution);
        context.getVertexConsumers().draw();

        // 恢复矩阵
        context.getMatrices().pop();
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

    private void drawPreviewText(DrawContext context, Text text, int x, int y, int color) {
        drawPreviewText(context, text, x, y, color, "默认", 2);
    }

    private void drawPreviewText(DrawContext context, Text text, int x, int y, int color,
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
            int textWidth = textRenderer.getWidth(text);
            int centeredX = x - textWidth / 2;
            int a = (color >> 24) & 0xFF;
            int r = (color >> 16) & 0xFF;
            int g = (color >> 8)  & 0xFF;
            int b =  color        & 0xFF;
            RenderSystem.setShaderColor(r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f);
            context.drawText(textRenderer, text, centeredX, y, 0xFFFFFFFF, false);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    // 获取当前群系名称
    private Text getCurrentBiomeText() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            return Text.translatable("better-biome-display.unknown_biome");
        }
        BlockPos pos = mc.player.getBlockPos();
        var biomeEntry = mc.world.getBiome(pos);
        var biomeKey = biomeEntry.getKey().orElse(null);
        if (biomeKey == null) {
            return Text.translatable("better-biome-display.unknown_biome");
        }
        Identifier biomeId = biomeKey.getValue();
        return Text.translatable("biome." + biomeId.getNamespace() + "." + biomeId.getPath());
    }

    // 获取当前维度名称
    private Text getCurrentDimensionText() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) {
            return Text.translatable("better-biome-display.unknown_dimension");
        }
        var dimensionKey = mc.world.getRegistryKey();
        Identifier dimensionId = dimensionKey.getValue();
        return Text.translatable("dimension." + dimensionId.getNamespace() + "." + dimensionId.getPath());
    }

    @Override
    public void close() {
        super.close();
        HudRenderer.isInSettingsScreen = false;
    }
}

