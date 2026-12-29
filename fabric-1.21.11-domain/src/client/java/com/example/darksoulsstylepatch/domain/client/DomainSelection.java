package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.DomainBox;
import com.example.darksoulsstylepatch.domain.DomainBoxSet;

/**
 * 客户端选区状态机（PS 式选区逻辑）。
 *
 * 完整逻辑（按用户最终规范）：
 * - 新选区(NEW)：画一块区域后，切换模式进入"编辑选区阶段"；切回 NEW 时第一次左键=取消前面所有操作并选角1
 * - 添加到选区(ADD)：绘制区域→shift+双击左键确认(并集，重叠合并)→可连续绘制无需切换模式；shift+双击右键=撤回正在绘制的部分
 * - 从选区减去(SUBTRACT)：绘制区域→shift+双击左键确认(差集)→可连续绘制；shift+双击右键=撤回正在绘制的部分
 * - shift+左键待确认 与 shift+右键待确认 严格区分：双击左键才确认，双击右键才撤销，混用无效
 * - 待确认状态下普通左键=取消待确认(不选角点)
 * - 换下法杖不重置状态；每次换回法杖默认 NEW 模式但保留进度
 * - NEW 模式：shift+双击左键=创建领域(或更新修改中的领域)，shift+双击右键=撤销全部操作
 * - 修改领域模式(editingMode)：NEW 模式下左键无效(防误删领域)，需先 shift+双击右键清空该领域选区
 */
public class DomainSelection {

    /** 编辑模式（右键循环切换）。 */
    public enum Mode {
        NEW("新选区", 0xFFFFFFFF),
        ADD("添加到选区", 0xFF00FF00),
        SUBTRACT("从选区减去", 0xFFFF0000);

        public final String displayName;
        public final int previewColor;

        Mode(String displayName, int previewColor) {
            this.displayName = displayName;
            this.previewColor = previewColor;
        }
    }

    private Mode mode = Mode.NEW;
    private boolean hasCorner1 = false;
    private boolean hasCorner2 = false;
    private int corner1X, corner1Y, corner1Z;
    private int corner2X, corner2Y, corner2Z;
    private boolean pending = false;
    private boolean pendingIsConfirm = true; // true=shift左键确认待确认；false=shift右键撤销待确认

    /** 已确认累积的选区集合。 */
    private DomainBoxSet accumulated = DomainBoxSet.empty();

    /** 修改领域模式（点击"修改当前/所在领域"按钮后为 true）。 */
    private boolean editingMode = false;

    /** 修改中的领域 id（editingMode 时有效）。 */
    private java.util.UUID editingDomainId = null;

    /** 进入修改模式时该领域的原形状快照（供"撤销修改"恢复）。 */
    private DomainBoxSet originalShape = null;

    // ========== 查询 ==========
    public boolean isPending() { return pending; }
    public boolean isPendingConfirm() { return pendingIsConfirm; }
    public Mode getMode() { return mode; }
    public boolean isEditingMode() { return editingMode; }
    public java.util.UUID getEditingDomainId() { return editingDomainId; }
    public boolean hasCorner1() { return hasCorner1; }
    public boolean hasCorner2() { return hasCorner2; }
    public int getCorner1X() { return corner1X; }
    public int getCorner1Y() { return corner1Y; }
    public int getCorner1Z() { return corner1Z; }
    public int getCorner2X() { return corner2X; }
    public int getCorner2Y() { return corner2Y; }
    public int getCorner2Z() { return corner2Z; }

    public DomainBox getWorkingBox() {
        if (!hasCorner1 || !hasCorner2) return null;
        DomainBox box = DomainBox.fromCorners(corner1X, corner1Y, corner1Z, corner2X, corner2Y, corner2Z);
        return box.isValid() ? box : null;
    }

    public DomainBoxSet getAccumulated() { return accumulated; }

    /** 最终选区形状 = 累积选区 ∪ 当前 workingBox。 */
    public DomainBoxSet getCurrentShape() {
        DomainBox box = getWorkingBox();
        return box != null ? accumulated.union(box) : accumulated;
    }

    public int getPreviewColor() {
        if (pending) return 0xFF0000FF;
        return mode.previewColor;
    }

    // ========== 法杖切换 ==========
    /** 换回法杖时调用：默认 NEW 模式，保留进度（不重置）。 */
    public void onWandEquipped() {
        mode = Mode.NEW;
    }

    /** 换下法杖：不重置任何状态。 */

    // ========== 模式切换 ==========
    /** 右键循环切换模式。切换不会更改已选选区，只是进入下一步的编辑阶段。 */
    public void cycleMode() {
        Mode next = Mode.values()[(mode.ordinal() + 1) % Mode.values().length];
        setMode(next);
    }

    /** 直接设置模式。 */
    public void setMode(Mode newMode) {
        if (newMode == mode) return;
        // 新选区(NEW)画完区域后切换模式：把当前 workingBox 固化为基础选区（不丢弃，进入编辑选区阶段）
        if (mode == Mode.NEW && !pending) {
            DomainBox box = getWorkingBox();
            if (box != null) {
                accumulated = accumulated.union(box);
                clearWorking();
            }
        }
        // 新增/减去(ADD/SUBTRACT)正在绘制区域时切换模式：撤销当前操作（不固化）
        if (mode != Mode.NEW && !pending && getWorkingBox() != null) {
            clearWorking();
        }
        mode = newMode;
        // 切换模式不重置 pending/accumulated
    }

    // ========== 左键：设定角点 / 取消待确认 ==========
    /**
     * 左键：
     * - 待确认状态下：仅取消待确认，不选择角点
     * - 修改领域模式 + NEW：左键无效（防误删领域，需先撤销全部）
     * - 普通 NEW 模式：第一次左键=取消前面所有操作并选角1；之后左键=选角2
     * - ADD/SUBTRACT：选角1/角2
     */
    public void setCorner(int x, int y, int z) {
        // 待确认时左键仅取消待确认
        if (pending) {
            pending = false;
            return;
        }
        // 修改领域模式 + NEW：左键无效（除非已撤销全部，即 accumulated 为空）
        if (editingMode && mode == Mode.NEW && !accumulated.isEmpty()) {
            return;
        }
        // 普通 NEW 模式：第一次左键清空前面所有操作（重新选角1）
        if (!editingMode && mode == Mode.NEW && !hasCorner1 && !accumulated.isEmpty()) {
            accumulated = DomainBoxSet.empty();
        }
        if (!hasCorner1) {
            corner1X = x; corner1Y = y; corner1Z = z;
            hasCorner1 = true;
            hasCorner2 = false;
        } else {
            corner2X = x; corner2Y = y; corner2Z = z;
            hasCorner2 = true;
        }
    }

    // ========== Shift+左键：进入"确认"待确认 / 确认操作 ==========
    public void shiftLeftClick() {
        if (pending) {
            if (pendingIsConfirm) {
                confirmWorking();
            }
            // 混用：pendingIsConfirm=false（右键待确认）时，shift+左键无效
            pending = false;
            return;
        }
        pending = true;
        pendingIsConfirm = true;
    }

    // ========== Shift+右键：进入"撤销"待确认 / 撤销操作 ==========
    public void shiftRightClick() {
        if (pending) {
            if (!pendingIsConfirm) {
                // NEW 模式：撤销全部操作；ADD/SUBTRACT：仅撤销正在绘制的部分
                if (mode == Mode.NEW) {
                    cancelAll();
                } else {
                    cancelWorking();
                }
            }
            // 混用：pendingIsConfirm=true（左键待确认）时，shift+右键无效
            pending = false;
            return;
        }
        pending = true;
        pendingIsConfirm = false;
    }

    // ========== 确认/撤销操作 ==========
    /**
     * 确认当前 workingBox（shift+双击左键触发）：
     * - NEW：并集到累积选区（创建或更新领域时使用最终形状）
     * - ADD：并集（重叠合并）
     * - SUBTRACT：差集
     * 确认后清空 workingBox，可连续绘制下一块。
     */
    private void confirmWorking() {
        DomainBox box = getWorkingBox();
        if (box == null) return;
        if (mode == Mode.SUBTRACT) {
            accumulated = accumulated.subtract(box);
        } else {
            accumulated = accumulated.union(box);
        }
        clearWorking();
    }

    /** 撤销正在绘制的部分（shift+双击右键触发）：仅清空 workingBox，不影响累积选区。 */
    private void cancelWorking() {
        clearWorking();
    }

    // ========== NEW 模式下的特殊操作 ==========
    /** NEW 模式下 shift+双击右键：撤销全部操作（普通模式清空选区；修改领域模式=清空领域选区）。 */
    public void cancelAll() {
        pending = false;
        clearWorking();
        accumulated = DomainBoxSet.empty();
    }

    /** 是否已选择任何选区（含累积和正在绘制）。 */
    public boolean hasAnySelection() {
        if (!accumulated.isEmpty()) return true;
        return getWorkingBox() != null;
    }

    // ========== 修改领域模式 ==========
    /**
     * 进入修改领域模式（点击"修改当前/所在领域"按钮）：取消所有未完成操作，领域进入可编辑状态。
     * 关键：用领域现有 shape 初始化 accumulated——这样玩家是在"领域现有形状"上做并/差，
     * 而不是在空集上操作（否则 SUBTRACT 会清空领域、ADD 会把领域变成新选区）。
     */
    public void enterEditingMode(java.util.UUID domainId) {
        pending = false;
        clearWorking();
        // 用领域现有 shape 初始化累积选区（merge 同时合并相邻矩形）
        Domain d = findDomain(domainId);
        accumulated = (d != null && d.shape != null && !d.shape.isEmpty())
                ? DomainBoxSet.merge(d.shape.getBoxes())
                : DomainBoxSet.empty();
        // 快照进入修改前的形状（用于"撤销修改"一键复原）
        originalShape = (d != null && d.shape != null && !d.shape.isEmpty())
                ? new DomainBoxSet(new java.util.ArrayList<>(d.shape.getBoxes()))
                : DomainBoxSet.empty();
        editingMode = true;
        editingDomainId = domainId;
        mode = Mode.NEW;
    }

    private Domain findDomain(java.util.UUID id) {
        if (id == null) return null;
        for (Domain d : DomainManager.getAll()) {
            if (d.id.equals(id)) return d;
        }
        return null;
    }

    /** 退出修改领域模式（领域修改完成或关闭界面）。 */
    public void exitEditingMode() {
        editingMode = false;
        editingDomainId = null;
        originalShape = null;
    }

    /**
     * 撤销进入修改后的所有操作：把领域形状恢复为进入修改前的快照并退出编辑状态。
     * 用于"撤销修改"按钮（防止操作失误）。返回是否成功执行了撤销。
     */
    public boolean undoEditing() {
        if (!editingMode) return false;
        Domain d = findDomain(editingDomainId);
        DomainBoxSet restore = originalShape != null ? originalShape : DomainBoxSet.empty();
        if (d != null) {
            d.shape = restore;
            DomainManager.put(d);
            com.example.darksoulsstylepatch.domain.client.DomainClientNetwork.sendCreateUpdate(
                    d, com.example.darksoulsstylepatch.domain.network.DomainPayloads.CHANGE_SHAPE);
        }
        exitEditingMode();
        accumulated = DomainBoxSet.empty();
        clearWorking();
        mode = Mode.NEW;
        return true;
    }

    // ========== 清理 ==========
    /** 完全重置（退出游戏/确认创建后）。 */
    public void reset() {
        pending = false;
        clearWorking();
        accumulated = DomainBoxSet.empty();
        editingMode = false;
        editingDomainId = null;
        originalShape = null;
        mode = Mode.NEW;
    }

    public void clearWorking() {
        hasCorner1 = false;
        hasCorner2 = false;
    }
}
