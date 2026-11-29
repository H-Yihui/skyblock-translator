package com.npctranslator.service.chat.domain;

import net.minecraft.network.chat.Component;

/**
 * 入站聊天消息记录实体：保存生成的唯一消息 ID、原始富文本组件及 Base64 编码后备原文。
 */
public record ChatMessageRecord(
        String msgId,
        Component original,
        String base64
) {
}
