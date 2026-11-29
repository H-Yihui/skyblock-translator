package com.npctranslator.service.item.domain;

import com.npctranslator.config.enums.TranslationProvider;

/**
 * 物品提示框热键触发的动作值对象（替代分散的 6 套服务商布尔分支）。
 */
public record TooltipAction(ActionType type, TranslationProvider provider) {
    /** 动作类型：翻译或切换还原、强制 AI 重译、还原原文。 */
    public enum ActionType {
        TRANSLATE_OR_TOGGLE,
        FORCE_RETRANSLATE,
        REVERT
    }

    /** 构造按指定服务商切换翻译/还原的动作。 */
    public static TooltipAction toggle(TranslationProvider provider) {
        return new TooltipAction(ActionType.TRANSLATE_OR_TOGGLE, provider);
    }

    /** 构造按指定服务商强制跳过短语库并重走 AI 的动作。 */
    public static TooltipAction forceRetranslate(TranslationProvider provider) {
        return new TooltipAction(ActionType.FORCE_RETRANSLATE, provider);
    }

    /** 构造还原英文原文动作。 */
    public static TooltipAction revert() {
        return new TooltipAction(ActionType.REVERT, null);
    }
}
