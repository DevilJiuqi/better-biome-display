package com.example.darksoulsstylepatch.domain.item;

import net.minecraft.item.Item;

/**
 * 领域魔杖（Domain Wand）：用于设定选区角点、切换编辑模式、确认/撤销选区。
 * 具体交互逻辑在客户端输入监听中处理。
 */
public class DomainWand extends Item {

    public DomainWand(Settings settings) {
        super(settings);
    }
}
