package com.npctranslator.service.chat.domain;

/**
 * 最近 NPC 对话历史记录（用于在翻译被拆分成多行的长对话时提供前后文）。
 */
public record NpcLine(
        String id,
        long time,
        String speaker,
        String text
) {
}
