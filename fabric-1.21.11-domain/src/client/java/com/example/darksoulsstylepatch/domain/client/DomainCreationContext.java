package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.Domain;
import com.example.darksoulsstylepatch.domain.DomainBoxSet;

/**
 * 领域编辑上下文（客户端临时状态）。
 * 魔杖选区确认后，跨命名界面/参数设置界面传递选区形状和名称。
 * 也用于"修改当前领域"时打开已有领域的设置界面。
 */
public class DomainCreationContext {

    /** 当前选区形状（多矩形集合；若为 null 表示无选区）。 */
    public DomainBoxSet selection;

    /** 临时编辑模式（新选区/添加/减去），用于创建或追加到临时选区。 */
    public DomainSelection.Mode mode;

    /** 已输入的领域名称（命名界面确认后写入）。 */
    public String pendingName = null;

    /** 正在编辑的领域（新建时为 null，修改已有领域时非 null）。 */
    public Domain editingDomain = null;

    public DomainCreationContext(DomainBoxSet selection, DomainSelection.Mode mode) {
        this.selection = selection;
        this.mode = mode;
    }

    /** 是否为修改已有领域。 */
    public boolean isEditingExisting() {
        return editingDomain != null;
    }
}
