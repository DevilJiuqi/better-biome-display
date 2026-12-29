package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.DomainBoxSet;
import com.example.darksoulsstylepatch.domain.item.DomainItems;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * 领域魔杖客户端输入处理（PS 式选区逻辑）。
 *
 * 按键逻辑：
 * - 左键：设定角点（待确认状态下仅取消待确认）
 * - 右键：循环切换模式（新选区/添加到选区/从选区减去）
 * - Shift+左键：第一次进入"确认"待确认，第二次确认操作
 * - Shift+右键：第一次进入"撤销"待确认，第二次撤销操作（NEW=撤销全部，ADD/SUBTRACT=撤销正在绘制部分）
 * - 换回法杖：默认 NEW 模式但保留进度；换下法杖不重置状态
 */
public class DomainInputHandler {

    private static final DomainSelection selection = new DomainSelection();
    private static boolean wasAttackPressed = false;
    private static boolean wasUsePressed = false;
    private static boolean wasHoldingWand = false;

    private DomainInputHandler() {}

    public static DomainSelection getSelection() {
        return selection;
    }

    /**
     * 发起"修改领域形状"编辑会话（点"修改当前/所在领域"按钮）：
     * 先申请服务端编辑锁（并发编辑锁，规格十.7），拿到锁后才真正进入编辑并执行 onEnter；
     * 被他人锁定则回调 onDenied(持锁玩家名)。若已在编辑同一领域则直接 onEnter。
     */
    public static void beginShapeEdit(com.example.darksoulsstylepatch.domain.Domain d,
                                      Runnable onEnter,
                                      java.util.function.Consumer<String> onDenied) {
        if (d == null) return;
        if (selection.isEditingMode() && selection.getEditingDomainId() != null) {
            if (selection.getEditingDomainId().equals(d.id)) {
                if (onEnter != null) onEnter.run();
                return;
            }
            // 正在编辑另一个领域：放弃旧会话（先释放旧锁，再申请新锁）
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendEditLockRelease(selection.getEditingDomainId());
            selection.exitEditingMode();
            selection.reset();
        }
        com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.requestEditLock(d.id,
                () -> {
                    selection.enterEditingMode(d.id);
                    if (onEnter != null) onEnter.run();
                },
                onDenied);
    }

    /** 每 tick 调用，处理魔杖输入。 */
    public static void handleInput(MinecraftClient client) {
        if (client.player == null || client.world == null) return;
        if (client.currentScreen != null) return; // 不处理 GUI 打开时

        PlayerEntity player = client.player;
        boolean holdingWand = player.getMainHandStack().getItem() == DomainItems.DOMAIN_WAND;

        // 换回法杖的边沿：默认 NEW 模式，保留进度
        if (holdingWand && !wasHoldingWand) {
            selection.onWandEquipped();
        }
        wasHoldingWand = holdingWand;

        if (!holdingWand) {
            // 换下法杖：不重置状态（进度保留），仅更新按键状态
            wasAttackPressed = false;
            wasUsePressed = false;
            return;
        }

        boolean attackPressed = client.options.attackKey.isPressed();
        boolean usePressed = client.options.useKey.isPressed();
        boolean shiftPressed = isShiftPressed(client);

        // 左键点击（攻击键上升沿）
        if (attackPressed && !wasAttackPressed) {
            if (shiftPressed) {
                // Shift+左键：第一次进入确认待确认，第二次确认
                boolean wasConfirmPending = selection.isPending() && selection.isPendingConfirm();
                selection.shiftLeftClick();
                if (wasConfirmPending) {
                    // 确认完成：NEW 模式进入创建/更新流程
                    if (selection.getMode() == DomainSelection.Mode.NEW) {
                        confirmSelection(client);
                    } else {
                        // ADD/SUBTRACT 确认完成：修改领域模式下实时保存领域选区
                        if (selection.isEditingMode()) {
                            saveEditingDomain();
                        }
                    }
                }
            } else {
                // 左键：设定角点（待确认时取消待确认；NEW 首次左键清空重选角1）
                BlockPos pos = getTargetBlockPos(client);
                if (pos != null) {
                    selection.setCorner(pos.getX(), pos.getY(), pos.getZ());
                }
            }
            // 阻止实际攻击
            client.options.attackKey.setPressed(false);
            client.interactionManager.cancelBlockBreaking();
        }

        // 右键点击（使用键上升沿）
        if (usePressed && !wasUsePressed) {
            if (shiftPressed) {
                // Shift+右键：第一次进入撤销待确认，第二次撤销
                boolean wasCancelPending = selection.isPending() && !selection.isPendingConfirm();
                selection.shiftRightClick();
                // 修改领域模式 + NEW：撤销全部后清空该领域选区并保存
                if (wasCancelPending && selection.isEditingMode() && selection.getMode() == DomainSelection.Mode.NEW) {
                    saveEditingDomain();
                }
            } else {
                // 右键：循环切换模式（不影响已选选区，进入下一步编辑阶段）
                selection.cycleMode();
            }
        }

        wasAttackPressed = attackPressed;
        wasUsePressed = usePressed;
    }

    /**
     * NEW 模式确认后：创建新领域（进命名界面）或更新修改中的领域。
     */
    private static void confirmSelection(MinecraftClient client) {
        DomainBoxSet finalShape = selection.getAccumulated();
        if (finalShape.isEmpty()) return;

        // 合并后才是真正要用的形状（上限/重叠都以它为准）
        DomainBoxSet merged = DomainBoxSet.merge(finalShape.getBoxes());
        boolean editing = selection.isEditingMode();
        java.util.UUID editingId = editing ? selection.getEditingDomainId() : null;

        // ===== 统一校验：边长(A1 外接) / 矩形数 / 重叠 /（新建时）数量 =====
        String err = validateShape(merged, editingId);
        if (err != null) {
            com.example.darksoulsstylepatch.util.BbdLog.diag("[BBD-DIAG] 选区被拒: " + err);
            if (client.player != null) {
                client.player.sendMessage(net.minecraft.text.Text.literal(err), false);
            }
            // **不清空选区**：玩家可以直接补/拆，不用从起点重画
            return;
        }

        if (editing) {
            // 修改领域：校验通过才提交
            Domain d = findDomainById(editingId);
            if (d != null) {
                d.shape = merged;
                DomainManager.put(d);
                // 只提交形状：名字/HUD 参数/权限保持服务端当前值，不会被本地旧快照覆盖
                com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendCreateUpdate(
                        d, com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_SHAPE);
                // 编辑完成，释放服务端锁
                com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendEditLockRelease(d.id);
            }
            selection.exitEditingMode();
            selection.reset();
            client.player.sendMessage(net.minecraft.text.Text.translatable("domain.edit.updated"), true);
        } else {
            // 创建新领域：校验通过才进命名界面
            selection.reset();
            DomainCreationContext ctx = new DomainCreationContext(merged, DomainSelection.Mode.NEW);
            client.setScreen(new DomainNamingScreen(ctx));
        }
    }

    /**
     * 领域形状校验（新建 / 修改共用）。
     *
     * 1. 边长：**外接范围**（含中间空隙），X/Y/Z 三轴各算一次，任一超过上限就拒
     * 2. 矩形数：合并后的数量
     * 3. 重叠：与已有领域相交就拒（修改时排除自己）
     * 4. 数量：仅新建时检查（修改不增加数量）
     *
     * @param editingId 修改时的领域 id（重叠检查排除它）；新建传 null
     * @return 给玩家看的提示（含具体超出量）；null = 通过
     */
    private static String validateShape(DomainBoxSet shape, java.util.UUID editingId) {
        if (shape == null || shape.isEmpty()) return "选区为空";

        // ① 边长：外接范围（含中间空隙），与服务端口径一致
        int longest = shape.getExtentLength();
        int maxEdge = Math.max(1, com.example.darksoulsstylepatch.config.ModConfig.domainMaxEdgeLength);
        if (longest > maxEdge) {
            return "领域尺寸超过限制：最长边 " + longest + " 格，超出 " + (longest - maxEdge)
                    + " 格（上限 " + maxEdge + " 格）";
        }

        // ② 矩形数
        int maxBoxes = Math.max(1, com.example.darksoulsstylepatch.config.ModConfig.domainMaxBoxes);
        if (shape.size() > maxBoxes) {
            return "领域矩形数量超过限制：" + shape.size() + " 个，超出 " + (shape.size() - maxBoxes)
                    + " 个（上限 " + maxBoxes + " 个）";
        }

        // ③ 重叠（修改时排除自己）
        for (Domain d : DomainManager.getAll()) {
            if (d == null || d.shape == null || d.shape.isEmpty()) continue;
            if (editingId != null && editingId.equals(d.id)) continue;
            if (shape.intersects(d.shape)) {
                return "领域与「" + (d.name == null ? "未命名" : d.name) + "」重叠，请调整选区";
            }
        }

        // ④ 数量（仅新建）：本地能数准就挡，数不准时服务端兜底
        if (editingId == null && MinecraftClient.getInstance().player != null) {
            java.util.UUID me = MinecraftClient.getInstance().player.getUuid();
            int maxCount = Math.max(1, com.example.darksoulsstylepatch.config.ModConfig.domainMaxPerPlayer);
            int owned = 0;
            for (Domain d : DomainManager.getManagedList()) {
                if (d != null && me.equals(d.owner)) owned++;
            }
            if (owned >= maxCount) {
                return "领域数量已达上限：" + owned + " 个（上限 " + maxCount + " 个），请先删除一个";
            }
        }
        return null;
    }

    private static Domain findDomainById(java.util.UUID id) {
        if (id == null) return null;
        for (Domain d : DomainManager.getAll()) {
            if (d.id.equals(id)) return d;
        }
        return null;
    }

    /** 修改领域模式下，把当前累积选区实时保存到被修改的领域（ADD/SUBTRACT 确认时调用）。 */
    private static void saveEditingDomain() {
        Domain d = findDomainById(selection.getEditingDomainId());
        if (d != null) {
            // 保存时合并相邻矩形，减少 box 数量
            DomainBoxSet acc = selection.getAccumulated();
            d.shape = acc.isEmpty() ? acc : DomainBoxSet.merge(acc.getBoxes());
            DomainManager.put(d);
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendCreateUpdate(
                    d, com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_SHAPE);
        }
    }

    private static boolean isShiftPressed(MinecraftClient client) {
        if (client.getWindow().getHandle() == 0L) return false;
        return GLFW.glfwGetKey(client.getWindow().getHandle(), GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(client.getWindow().getHandle(), GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
    }

    /** 获取玩家准星指向的方块位置。 */
    private static BlockPos getTargetBlockPos(MinecraftClient client) {
        if (client.crosshairTarget != null && client.crosshairTarget.getType() == HitResult.Type.BLOCK) {
            if (client.crosshairTarget instanceof net.minecraft.util.hit.BlockHitResult blockHit) {
                return blockHit.getBlockPos();
            }
            return BlockPos.ofFloored(client.crosshairTarget.getPos());
        }
        Vec3d eye = client.player.getCameraPosVec(1.0f);
        Vec3d look = client.player.getRotationVec(1.0f);
        Vec3d end = eye.add(look.multiply(5.0));
        return BlockPos.ofFloored(end);
    }
}
