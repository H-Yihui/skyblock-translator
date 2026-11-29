package com.npctranslator.service.translation;

import com.npctranslator.config.ModConfig;
import com.npctranslator.service.lexicon.Glossary;
import com.npctranslator.service.translation.domain.TranslationContext;
import com.npctranslator.text.TranslationUtil;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/**
 * AI 系统提示词构造器：注入用户自定义 Prompt、命中的术语表，以及基于显式上下文的菜单语义与 NPC 前后文提示。
 */
public final class SystemPromptBuilder {
    private SystemPromptBuilder() {}

    /** 按翻译上下文构造最终送往模型的 System Prompt。 */
    public static String build(String langName, String content, TranslationContext context) {
        if (context != null && context.customSystemPrompt() != null) {
            return context.customSystemPrompt();
        }
        ModConfig cfg = ModConfig.INSTANCE;
        boolean useGlossary = cfg != null && cfg.api.useGlossary;
        String customPrompt = cfg == null ? "" : cfg.api.customPrompt;
        boolean isTooltip = context == null || context.tooltip();

        Map<String, String> hits = useGlossary
                ? Glossary.index().hits(content, 80)
                : Collections.emptyMap();
        String prompt = TranslationUtil.buildSystemPrompt(isTooltip, langName, customPrompt, hits);

        if (isTooltip && context != null && context.menuName() != null) {
            String menu = context.menuName();
            prompt += "\nMENU:\nThese lines come from the in-game menu \"" + menu
                    + "\". Use it to pick the right meaning.\n";
            if (menu.toLowerCase(Locale.ROOT).contains("bazaar")) {
                prompt += "In Bazaar menus use: Bazaar = 集市, Buy Order = 收购订单, Sell Offer = 出售挂单, "
                        + "Instant Buy = 即时购买, Instant Sell = 即时出售, products = 种商品.\n";
            }
        }
        if (!isTooltip && context != null && context.npcContext() != null) {
            prompt += "\nSPLIT DIALOGUE:\nThis NPC line is one part of a longer speech that Hypixel split over several chat lines. "
                    + "The neighbouring lines are given ONLY so you understand the meaning; do NOT translate or output them. "
                    + "Translate only the given line, so that it reads naturally as that part of the whole sentence.\n"
                    + context.npcContext() + "\n";
        }
        return prompt;
    }
}
