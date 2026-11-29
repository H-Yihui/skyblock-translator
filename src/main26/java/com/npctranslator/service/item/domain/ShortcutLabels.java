package com.npctranslator.service.item.domain;

/**
 * 物品提示框底部展示的快捷键名称值对象，由触发层从客户端按键绑定中读取后下发。
 */
public record ShortcutLabels(
        String translateKey,
        String revertKey,
        String pageKey,
        String menuKey,
        String reportKey
) {
}
