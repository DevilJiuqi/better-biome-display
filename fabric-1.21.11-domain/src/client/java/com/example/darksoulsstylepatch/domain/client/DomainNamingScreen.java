package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.DomainBox;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/**
 * 领域命名界面。设置领域自定义名称（上限 40 字，过滤控制字符），确认后进入参数设置界面。
 */
public class DomainNamingScreen extends Screen {

    private static final int MAX_NAME_LENGTH = 40;

    private final DomainCreationContext creationContext;
    private TextFieldWidget nameField;
    private ButtonWidget confirmButton;
    private String errorMessage = "";

    public DomainNamingScreen(DomainCreationContext creationContext) {
        super(Text.translatable("domain.screen.naming.title"));
        this.creationContext = creationContext;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        int centerY = this.height / 2;

        this.nameField = new TextFieldWidget(this.textRenderer, centerX - 100, centerY - 20, 200, 20,
                Text.translatable("domain.screen.naming.field"));
        this.nameField.setMaxLength(MAX_NAME_LENGTH);
        this.nameField.setText(creationContext.pendingName == null ? "" : creationContext.pendingName);
        // 注意：1.21.11 中 TextFieldWidget 必须用 addDrawableChild 才能被渲染（addSelectableChild 只让它可聚焦但不绘制）
        this.addDrawableChild(this.nameField);
        this.setInitialFocus(this.nameField);

        this.confirmButton = this.addDrawableChild(ButtonWidget.builder(
                Text.translatable("domain.screen.confirm"), b -> confirm())
                .dimensions(centerX - 110, centerY + 20, 100, 20).build());
        this.addDrawableChild(ButtonWidget.builder(
                Text.translatable("domain.screen.cancel"), b -> {
                    // 取消：若正在编辑已有领域则回到领域设置界面，否则直接关闭
                    if (creationContext.isEditingExisting() && creationContext.editingDomain != null) {
                        // keepSelectedDomain=true：取消重命名 → 回到**原先选中的那个领域**，不是列表第一个
                        net.minecraft.client.MinecraftClient.getInstance().setScreen(
                                new com.example.darksoulsstylepatch.client.BiomeSettingsScreen(creationContext.editingDomain, true));
                    } else {
                        close();
                    }
                })
                .dimensions(centerX + 10, centerY + 20, 100, 20).build());
    }

    private void confirm() {
        String name = nameField.getText().trim();
        if (name.isEmpty()) {
            errorMessage = Text.translatable("domain.screen.naming.error.empty").getString();
            return;
        }
        // 过滤控制字符
        if (hasControlCharacters(name)) {
            errorMessage = Text.translatable("domain.screen.naming.error.invalid").getString();
            return;
        }
        creationContext.pendingName = name;
        com.example.darksoulsstylepatch.domain.Domain domain;
        if (creationContext.isEditingExisting() && creationContext.editingDomain != null) {
            // 重命名已有领域：更新名字并保存
            domain = creationContext.editingDomain;
            domain.name = name;
            DomainManager.put(domain);
            // 同步到服务器持久化（只提交名字：形状/参数/权限保持服务端当前值）
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendCreateUpdate(
                    domain, com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_NAME);
            // 重命名后进入领域字体设置界面（keepSelectedDomain=true：就停在刚重命名的这个领域上）
            // 改名 → 贴图名也变了 → **立刻请求服务端按新名字现画一张**（否则会一直显示默认字体，
            // 得手动换一次字体再换回来才恢复）。
            try {
                com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendPreviewTextureRequest(domain);
            } catch (Exception ignored) {
            }
            MinecraftClient.getInstance().setScreen(new com.example.darksoulsstylepatch.client.BiomeSettingsScreen(domain, true));
        } else {
            // 新建领域：创建对象并初始化参数
            // 规格：**优先复用"本玩家之前创建的同名领域"的参数（三大模块的参数 + 自定义文件引用）**；
            //       没有同名领域 → 深拷贝全局群系参数。
            domain = new com.example.darksoulsstylepatch.domain.Domain();
            domain.name = name;

            // ⚠️ 必须补 owner 与 dimension：Domain() 构造函数不设这两个字段。
            //   缺 owner → 新领域被判定成"别人的、无权限的领域"（☆），排序掉到最后、进入的还会是别的领域；
            //   缺 dimension → 服务端按维度同步时它可能根本不出现。
            java.util.UUID me = MinecraftClient.getInstance().player != null
                    ? MinecraftClient.getInstance().player.getUuid() : null;
            domain.owner = me;
            domain.dimension = MinecraftClient.getInstance().world != null
                    ? MinecraftClient.getInstance().world.getRegistryKey().getValue().toString() : null;

            // 找"我自己创建的同名领域"（有多个则取最新创建的那个）
            com.example.darksoulsstylepatch.domain.Domain same = null;
            if (me != null) {
                for (com.example.darksoulsstylepatch.domain.Domain d : DomainManager.getByOwner(me)) {
                    if (d != null && name.equals(d.name) && (same == null || d.createdAt >= same.createdAt)) {
                        same = d;
                    }
                }
            }

            if (same != null) {
                // 复用同名领域的参数（自定义字体/背景图/音效文件的引用都在其中）
                domain.textConfig = com.example.darksoulsstylepatch.config.ModConfig.copyBiomeConfig(
                        same.textConfig != null ? same.textConfig
                                : com.example.darksoulsstylepatch.config.ModConfig.biomeDisplayConfig);
                if (same.backgroundConfig != null) {
                    com.example.darksoulsstylepatch.config.ModConfig.BackgroundDisplayConfig bgTmp =
                            new com.example.darksoulsstylepatch.config.ModConfig.BackgroundDisplayConfig();
                    bgTmp.biomeBackground = same.backgroundConfig;
                    domain.backgroundConfig = com.example.darksoulsstylepatch.config.ModConfig
                            .copyBackgroundConfig(bgTmp).biomeBackground;
                } else {
                    domain.backgroundConfig = com.example.darksoulsstylepatch.config.ModConfig.copyBackgroundConfig(
                            com.example.darksoulsstylepatch.config.ModConfig.backgroundDisplayConfig).biomeBackground;
                }
                if (same.soundConfig != null) {
                    com.example.darksoulsstylepatch.config.ModConfig.SoundDisplayConfig sndTmp =
                            new com.example.darksoulsstylepatch.config.ModConfig.SoundDisplayConfig();
                    sndTmp.biomeSound = same.soundConfig;
                    domain.soundConfig = com.example.darksoulsstylepatch.config.ModConfig
                            .copySoundConfig(sndTmp).biomeSound;
                } else {
                    domain.soundConfig = com.example.darksoulsstylepatch.config.ModConfig.copySoundConfig(
                            com.example.darksoulsstylepatch.config.ModConfig.soundDisplayConfig).biomeSound;
                }
            } else {
                // 无同名领域：用全局群系参数（原行为，深拷贝独立快照）
                domain.textConfig = com.example.darksoulsstylepatch.config.ModConfig
                        .copyBiomeConfig(com.example.darksoulsstylepatch.config.ModConfig.biomeDisplayConfig);
                domain.backgroundConfig = com.example.darksoulsstylepatch.config.ModConfig.copyBackgroundConfig(
                        com.example.darksoulsstylepatch.config.ModConfig.backgroundDisplayConfig).biomeBackground;
                domain.soundConfig = com.example.darksoulsstylepatch.config.ModConfig.copySoundConfig(
                        com.example.darksoulsstylepatch.config.ModConfig.soundDisplayConfig).biomeSound;
            }

            // 自定义字体再显式落定一次（防被任何残留状态带偏）：来源只有"我的同名领域"或"全局群系"
            String srcFont = domain.textConfig.getSelectedFont();
            if (srcFont == null || srcFont.isEmpty()) srcFont = "默认";
            domain.textConfig.setSelectedFont(srcFont);
            System.out.println("[BBD] 新建领域参数来源=" + (same != null ? "我自己创建的同名领域" : "全局群系设置")
                    + " font=" + srcFont
                    + " | 全局群系字体=" + com.example.darksoulsstylepatch.config.ModConfig.biomeDisplayConfig.getSelectedFont()
                    + " | 公共fontConfig=" + com.example.darksoulsstylepatch.config.ModConfig.fontConfig.selectedFont);
            if (creationContext.selection != null) {
                // 保存时合并可合并的相邻矩形，减少矩形数量
                domain.shape = com.example.darksoulsstylepatch.domain.DomainBoxSet.merge(creationContext.selection.getBoxes());
            }
            // 领域重叠校验：选区与已创建的玩家领域重叠则无法创建
            if (domain.shape != null && overlapsAnyExisting(domain.shape)) {
                errorMessage = Text.translatable("domain.screen.naming.error.overlap").getString();
                return;
            }
            // 保存到客户端领域管理器
            DomainManager.put(domain);
            // 同步到服务器持久化
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendCreateUpdate(domain);
            // 打开领域字体模块设置界面（领域模式，三大模块共享同一 domain）
            // keepSelectedDomain=true：新建完就停在**这个新领域**上（不能被"参数切换表第一个"顶掉）
            MinecraftClient.getInstance().setScreen(new com.example.darksoulsstylepatch.client.BiomeSettingsScreen(domain, true));
        }
    }

    private static boolean hasControlCharacters(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isISOControl(c)) return true;
        }
        return false;
    }

    /** 选区是否与已有的玩家领域重叠（玩家创建的领域不可重叠）。 */
    private static boolean overlapsAnyExisting(com.example.darksoulsstylepatch.domain.DomainBoxSet shape) {
        for (com.example.darksoulsstylepatch.domain.Domain d : DomainManager.getAll()) {
            if (d.shape != null && !d.shape.isEmpty() && d.shape.intersects(shape)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        // 注意：不要手动调用 renderBackground()，super.render() 内部会渲染并模糊一次背景。
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, this.height / 2 - 45, 0xFFFFFFFF);

        // 选区信息预览（累积集合可能有多个 box，显示总 box 数）
        com.example.darksoulsstylepatch.domain.DomainBoxSet shape = creationContext.selection;
        if (shape != null && !shape.isEmpty()) {
            com.example.darksoulsstylepatch.domain.DomainBox box = shape.getBoxes().get(0);
            int count = shape.size();
            String info;
            if (count > 1) {
                info = Text.translatable("domain.screen.naming.selection_multi", count).getString();
            } else {
                info = Text.translatable("domain.screen.naming.selection",
                        box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ).getString();
            }
            context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(info), this.width / 2, this.height / 2 - 25, 0xFFAAAAAA);
        }

        super.render(context, mouseX, mouseY, delta);

        if (!errorMessage.isEmpty()) {
            TextRenderer tr = this.textRenderer;
            context.drawCenteredTextWithShadow(tr, Text.literal(errorMessage), this.width / 2, this.height / 2 + 48, 0xFFFF5555);
        }
    }

}
