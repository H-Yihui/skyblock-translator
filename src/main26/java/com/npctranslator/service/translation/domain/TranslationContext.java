package com.npctranslator.service.translation.domain;

/**
 * 翻译请求的显式上下文值对象：承载菜单隔离名、NPC 对话前后文及界面类型，
 * 取代跨虚拟线程易漏清理的隐式 {@code ThreadLocal} 状态。
 */
public record TranslationContext(
        String menuName,
        String npcContext,
        boolean tooltip,
        String customSystemPrompt
) {
    /** 构造默认提示框翻译上下文（无菜单隔离）。 */
    public static TranslationContext forTooltip(String menuName) {
        return new TranslationContext(menuName, null, true, null);
    }

    /** 构造聊天翻译上下文（附带 NPC 对话前后文）。 */
    public static TranslationContext forChat(String npcContext) {
        return new TranslationContext(null, npcContext, false, null);
    }

    /** 构造聊天输入框反译上下文（指定专用 System Prompt）。 */
    public static TranslationContext forChatInput(String systemPrompt) {
        return new TranslationContext(null, null, false, systemPrompt);
    }
}
