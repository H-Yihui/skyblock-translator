package com.npctranslator.service.telemetry.domain;

import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 提示框问题快照实体：保存最近一次悬停物品的原始与实际显示组件列表及所在菜单名。
 */
public record TooltipSnapshot(
        List<Component> original,
        List<Component> shown,
        String menu
) {
}
