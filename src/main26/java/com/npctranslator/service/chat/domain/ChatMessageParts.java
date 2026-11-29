package com.npctranslator.service.chat.domain;

/**
 * 聊天消息前缀与正文拆分结果：用于保留玩家聊天头原样样式并隔离语言检测与 AI 翻译范围。
 *
 * @param prefix     原样保留的聊天前缀（含原始 § 格式码与 ": " 分隔符）；无前缀时为空字符串
 * @param body       待检测或待翻译的正文内容（含原始 § 格式码）
 * @param playerChat 是否命中玩家公屏、频道或私聊前缀（区别于 [NPC] 与纯系统消息）
 */
public record ChatMessageParts(String prefix, String body, boolean playerChat) {
    /** 是否存在非空聊天前缀。 */
    public boolean hasPrefix() {
        return prefix != null && !prefix.isEmpty();
    }

    /** 将翻译后的正文拼回原始前缀，完整保留前缀样式、玩家名与分隔符。 */
    public String joinWith(String translatedBody) {
        String bodyText = translatedBody == null ? "" : translatedBody;
        return hasPrefix() ? prefix + bodyText : bodyText;
    }
}
