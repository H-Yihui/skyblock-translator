package com.npctranslator.service.item.domain;

import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;

/**
 * 单个物品提示框的组装结果：完整译文提示框及每行替换映射表。
 */
public record ItemTooltipResult(
        List<Component> tooltip,
        Map<String, List<Component>> lineMap,
        boolean changed
) {
}
