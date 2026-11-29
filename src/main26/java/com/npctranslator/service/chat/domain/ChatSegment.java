package com.npctranslator.service.chat.domain;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;

/**
 * 按相同点击与悬停交互事件拆分出来的连续聊天文本片段。
 */
public record ChatSegment(
        String formatted,
        ClickEvent click,
        HoverEvent hover
) {
}
